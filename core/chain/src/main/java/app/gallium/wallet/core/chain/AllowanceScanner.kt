package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SenderKey
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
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

/**
 * What a scan found. [complete] is false when some permission may be missing: too many of them, too slow, the explorer
 * cut its answer or didn't give one, or an allowance couldn't be read. [circleComplete] says the same about Circle's
 * own tokens only, which a stranger's spam or a broken token can't spoil.
 */
data class AllowanceReport(
    val allowances: List<TokenAllowance>,
    val complete: Boolean,
    val circleComplete: Boolean = complete,
)

/**
 * Finds the ERC-20 permissions a wallet has given. The explorer lists past Approval events; the current
 * amount is then read from each token contract, because a permission may have been used up or revoked since.
 *
 * The work is bounded: anyone can emit an Approval naming any wallet, so the number of (token, spender) pairs that
 * are checked, and the time the whole scan may take, are limited. Circle's own tokens are listed by contract and
 * checked first, so what matters most is not the part that is left out; if something was, the report says so.
 */
class AllowanceScanner @Inject constructor(
    private val explorer: ExplorerApi,
    private val rpc: ChainRpc,
    private val tokens: TokenReader,
) {
    suspend fun scan(owner: EvmAddress): List<TokenAllowance> = scanReport(owner).allowances

    suspend fun scanReport(owner: EvmAddress): AllowanceReport = coroutineScope {
        // Circle's tokens by contract first: the general list is cut off at some size, and anyone can fill it.
        val circleEvents = ArrayList<ApprovalEvent>()
        var circleAnswers = 0
        var circleListed = true
        for (token in Asset.entries.map(rpc.network::tokenOf)) {
            val log = try {
                explorer.tokenApprovalLog(owner, token)
            } catch (_: ChainException) {
                // The general list below still covers this token. Don't spend requests on an explorer that says no.
                circleListed = false
                break
            }
            circleAnswers++
            circleEvents += log.events
            if (!log.complete) circleListed = false
        }
        val general = try {
            explorer.approvalLog(owner)
        } catch (e: ChainException) {
            if (circleAnswers == 0) throw e
            null
        }
        // Either way of listing is enough to know all of Circle's.
        val circleLogged = circleListed || general?.complete == true

        val eventsOf = (circleEvents + general?.events.orEmpty()).groupBy { it.token to it.spender }
        val all = eventsOf
            .map { (pair, events) -> Triple(pair.first, pair.second, events.mapNotNull { it.timestamp }.maxOrNull()) }
            // Circle's tokens first, then the most recent: what is cut off is the oldest noise.
            .sortedWith(
                compareByDescending<Triple<EvmAddress, EvmAddress, Long?>> { rpc.network.assetOf(it.first) != null }
                    .thenByDescending { it.third ?: 0 },
            )
        val pairs = all.take(MAX_PAIRS)

        val limit = Semaphore(PARALLEL_CALLS)
        val found = ConcurrentLinkedQueue<TokenAllowance>()
        // The pairs whose amount is known. A failed or unfinished read is not "no permission".
        val checked = ConcurrentHashMap.newKeySet<Pair<EvmAddress, EvmAddress>>()
        withTimeoutOrNull(DEADLINE_MILLIS) {
            pairs.map { (token, spender, lastApprovedAt) ->
                async {
                    limit.withPermit {
                        val official = rpc.network.assetOf(token)
                        // The explorer only says a permission existed; the token contract says what's left of it now.
                        val events = eventsOf.getValue(token to spender)
                        val amount = readAllowance(token, owner, spender, events)
                            ?: (if (official != null) readAllowance(token, owner, spender, events) else null)
                            ?: return@withPermit
                        if (amount.signum() != 0) {
                            found += TokenAllowance(
                                token = token,
                                tokenInfo = tokens.info(token),
                                spender = spender,
                                spenderName = spenderName(spender),
                                amount = amount,
                                lastApprovedAt = lastApprovedAt,
                                official = official,
                            )
                        }
                        checked += token to spender
                    }
                }
            }.awaitAll()
        }
        val circlePairs = all.filter { rpc.network.assetOf(it.first) != null }
        AllowanceReport(
            allowances = found.toList()
                // Circle's tokens first: a stranger's token can't take the person's money, whatever it claims.
                .sortedWith(
                    compareByDescending<TokenAllowance> { it.official != null }
                        .thenByDescending { it.unlimited }
                        .thenByDescending { it.lastApprovedAt ?: 0 },
                ),
            complete = general?.complete == true && all.all { (it.first to it.second) in checked },
            circleComplete = circleLogged && circlePairs.all { (it.first to it.second) in checked },
        )
    }

    /**
     * Null when the amount couldn't be read. A stranger's contract that answers with something else than one word, or
     * fails by its own doing, has no permission to show unless the wallet itself gave one: counted as unread, one
     * airdropped contract would leave every list incomplete for good. Circle's tokens never do that, so theirs stays
     * unread.
     */
    private suspend fun readAllowance(
        token: EvmAddress,
        owner: EvmAddress,
        spender: EvmAddress,
        events: List<ApprovalEvent>,
    ): BigInteger? {
        try {
            val reply = rpc.call(token, Erc20.allowance(owner, spender))
            if (reply.size == Abi.WORD) return Abi.uint(reply)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isContractFailure(e)) return null
        }
        if (rpc.network.assetOf(token) != null) return null
        return try {
            BigInteger.ZERO.takeUnless { approvedByOwner(owner, events) }
        } catch (_: ChainException) {
            null
        }
    }

    /**
     * Whether the wallet itself signed a transaction behind [events] and the last of them left a permission. Any contract
     * can emit an Approval naming any wallet, but it can't sign for it. A permission given by a signed permit is not
     * recognized: somebody else sent that transaction.
     */
    private suspend fun approvedByOwner(owner: EvmAddress, events: List<ApprovalEvent>): Boolean {
        val newestFirst = events.asReversed().sortedByDescending { it.blockNumber }
        if (newestFirst.firstOrNull()?.amount?.signum() == 0) return false
        return newestFirst.distinctBy { it.transactionHash }.take(MAX_ORIGINS).any { event ->
            val hash = event.transactionHash ?: return@any false
            val signed = rpc.signedTransaction(hash)
                ?: event.transactionIndex?.let { rpc.signedTransactionAt(event.blockNumber, it) }
            signed != null && SenderKey.recover(signed, owner) != null
        }
    }

    /** The node ran the call and the contract made it fail; any other error says nothing about the contract. */
    private fun isContractFailure(e: Exception): Boolean = e is ChainException && e.rejectedByNode &&
        (e.rpcCode == EXECUTION_ERROR || CONTRACT_FAILURES.any { e.message.orEmpty().contains(it, ignoreCase = true) })

    private suspend fun spenderName(spender: EvmAddress): String? = try {
        explorer.contractName(spender)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val PARALLEL_CALLS = 6

        /** Most transactions looked at to tell whether the wallet itself approved a token that doesn't answer. */
        private const val MAX_ORIGINS = 3

        /** The JSON-RPC code of a reverted `eth_call`; some nodes send only the words. */
        private const val EXECUTION_ERROR = 3L

        /** What nodes say when the contract's own code ended the call. */
        private val CONTRACT_FAILURES = listOf(
            "execution reverted",
            "invalid opcode",
            "out of gas",
            "stack underflow",
            "stack overflow",
            "stack limit reached",
            "invalid jump",
        )

        /** Most (token, spender) pairs whose allowance is read in one scan. */
        const val MAX_PAIRS = 200

        /** The whole scan stops here and reports what it has. */
        const val DEADLINE_MILLIS = 45_000L
    }
}
