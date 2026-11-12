package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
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

/**
 * Finds every ERC-20 permission a wallet has given. The explorer lists past Approval events; the current
 * amount is then read from each token contract, because a permission may have been used up or revoked since.
 */
class AllowanceScanner @Inject constructor(
    private val explorer: ExplorerApi,
    private val rpc: ChainRpc,
    private val tokens: TokenReader,
) {
    suspend fun scan(owner: EvmAddress): List<TokenAllowance> = coroutineScope {
        val pairs = explorer.approvalEvents(owner)
            .groupBy { it.token to it.spender }
            .map { (pair, events) -> Triple(pair.first, pair.second, events.mapNotNull { it.timestamp }.maxOrNull()) }
        val limit = Semaphore(PARALLEL_CALLS)
        pairs.map { (token, spender, lastApprovedAt) ->
            async {
                limit.withPermit {
                    // The explorer only says a permission existed; the token contract says what's left of it now.
                    val amount = runCatching { Abi.uint(rpc.call(token, Erc20.allowance(owner, spender)).copyOf(Abi.WORD)) }
                        .getOrNull()
                    if (amount == null || amount.signum() == 0) return@withPermit null
                    TokenAllowance(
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
            .filterNotNull()
            // Circle's tokens first: a stranger's token can't take the person's money, whatever it claims.
            .sortedWith(
                compareByDescending<TokenAllowance> { it.official != null }
                    .thenByDescending { it.unlimited }
                    .thenByDescending { it.lastApprovedAt ?: 0 },
            )
    }

    private companion object {
        const val PARALLEL_CALLS = 6
    }
}
