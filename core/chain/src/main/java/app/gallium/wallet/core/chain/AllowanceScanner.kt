package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withPermit

/** A live permission: [spender] may still move up to [amount] of [token] from the owner's wallet. */
data class TokenAllowance(
    val token: EvmAddress,
    val tokenInfo: TokenInfo,
    val spender: EvmAddress,
    val spenderName: String?,
    /** Raw token units. */
    val amount: BigInteger,
    /** Unix seconds of the latest approval, if known. */
    val lastApprovedAt: Long?,
    /**
     * Circle's own token at this address, or null for any other contract. Anyone can emit an Approval naming any
     * owner and answer `allowance()` and `symbol()` as it likes ("USDC", unlimited), so only this says whose money it is.
     */
    val official: Asset? = null,
) {
    val unlimited: Boolean get() = Erc20.isUnlimited(amount)
}

/** What a scan found; [complete] is false when it had to stop early (too many tokens, too slow, or the explorer cut its answer). */
data class AllowanceReport(val allowances: List<TokenAllowance>, val complete: Boolean)

/**
 * Finds the ERC-20 permissions a wallet has given. The explorer lists past Approval events; the current
 * amount is then read from each token contract, because a permission may have been used up or revoked since.
 *
 * The work is bounded: anyone can emit an Approval naming any wallet, so the number of (token, spender) pairs that
 * are checked, and the time the whole scan may take, are limited. Circle's own tokens are checked first, so what
 * matters most is never the part that is left out; if something was, the report says so.
 */
class AllowanceScanner @Inject constructor(
    private val explorer: ExplorerApi,
    private val rpc: ChainRpc,
    private val tokens: TokenReader,
) {
    suspend fun scan(owner: EvmAddress): List<TokenAllowance> = scanReport(owner).allowances

    suspend fun scanReport(owner: EvmAddress): AllowanceReport = coroutineScope {
        val log = explorer.approvalLog(owner)
        val all = log.events
            .groupBy { it.token to it.spender }
            .map { (pair, events) -> Triple(pair.first, pair.second, events.mapNotNull { it.timestamp }.maxOrNull()) }
            // Circle's tokens first, then the most recent: what is cut off is the oldest noise.
            .sortedWith(
                compareByDescending<Triple<EvmAddress, EvmAddress, Long?>> { rpc.network.assetOf(it.first) != null }
                    .thenByDescending { it.third ?: 0 },
            )
        val pairs = all.take(MAX_PAIRS)
        var complete = log.complete && all.size <= MAX_PAIRS

        val limit = Semaphore(PARALLEL_CALLS)
        val found = ConcurrentLinkedQueue<TokenAllowance>()
        val finished = withTimeoutOrNull(DEADLINE_MILLIS) {
            pairs.map { (token, spender, lastApprovedAt) ->
                async {
                    limit.withPermit {
                        // The explorer only says a permission existed; the token contract says what's left of it now.
                        val amount = runCatching { Abi.uint(rpc.call(token, Erc20.allowance(owner, spender))) }
                            .getOrNull()
                        if (amount == null || amount.signum() == 0) return@withPermit
                        found += TokenAllowance(
                            token = token,
                            tokenInfo = tokens.info(token),
                            spender = spender,
                            spenderName = runCatching { explorer.contractName(spender) }.getOrNull(),
                            amount = amount,
                            lastApprovedAt = lastApprovedAt,
                            official = rpc.network.assetOf(token),
                        )
                    }
                }
            }.awaitAll()
        }
        if (finished == null) complete = false
        AllowanceReport(
            allowances = found.toList()
                // Circle's tokens first: a stranger's token can't take the person's money, whatever it claims.
                .sortedWith(
                    compareByDescending<TokenAllowance> { it.official != null }
                        .thenByDescending { it.unlimited }
                        .thenByDescending { it.lastApprovedAt ?: 0 },
                ),
            complete = complete,
        )
    }

    companion object {
        private const val PARALLEL_CALLS = 6

        /** Most (token, spender) pairs whose allowance is read in one scan. */
        const val MAX_PAIRS = 200

        /** The whole scan stops here and reports what it has. */
        const val DEADLINE_MILLIS = 45_000L
    }
}
