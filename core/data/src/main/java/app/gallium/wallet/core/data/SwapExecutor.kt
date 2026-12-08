package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.nowSeconds
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapPlanner
import app.gallium.wallet.core.chain.swap.SwapQuote
import app.gallium.wallet.core.chain.swap.SwapQuoter
import app.gallium.wallet.core.chain.swap.SwapStep
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import javax.inject.Inject
import kotlinx.coroutines.delay

sealed interface SwapOutcome {
    /** The swap itself is in a block (or accepted, if [confirmed] is false). */
    data class Done(val explorerUrl: String, val confirmed: Boolean) : SwapOutcome

    /**
     * Stopped at [step] (0-based). [approvalsDone] is true when earlier steps went through: the money is untouched,
     * but the exact, short-lived permissions they gave stay until they expire.
     */
    data class Failed(val reason: SendFailure, val explorerUrl: String?, val step: Int, val approvalsDone: Boolean) : SwapOutcome
}

/**
 * Runs a [SwapPlan]: approvals first, then the swap, each as its own transaction signed with the one
 * phrase the person just approved. A step is priced only after the one before it is in a block, because the
 * swap can't even be estimated until its approvals exist. The swap's price is asked again right before it is signed:
 * if the pool now pays less than the minimum the person was shown, nothing is signed; if it pays more, the minimum
 * rises with it. The minimum never drops below the one shown, so the "at least" on the review always holds. What a bot
 * can take is therefore bounded by that shown minimum (the 0.2 % tolerance at review time), not by a fresh 0.2 %.
 */
class SwapExecutor @Inject constructor(
    private val planner: TransactionPlanner,
    private val swaps: SwapPlanner,
    private val quoter: SwapQuoter,
    private val sender: TransactionSender,
    private val rpc: ChainRpc,
) {
    suspend fun execute(
        phrase: SeedPhrase,
        owner: EvmAddress,
        plan: SwapPlan,
        onStep: (index: Int) -> Unit = {},
        nowSeconds: (suspend () -> Long)? = null,
    ): SwapOutcome {
        var lastUrl: String? = null
        var lastConfirmed = true
        plan.steps.forEachIndexed { index, step ->
            onStep(index)
            val quoteForStep = if (step == SwapStep.Swap) {
                freshQuote(plan.quote) ?: return SwapOutcome.Failed(SendFailure.NotSent, explorerUrl = null, step = index, approvalsDone = index > 0)
            } else {
                plan.quote
            }
            val call = swaps.callFor(step, quoteForStep, nowSeconds?.invoke() ?: rpc.nowSeconds())
            val quote = try {
                // Fails here if the price moved past the minimum, or an approval is missing: nothing was sent.
                planner.quote(owner, call.to, TokenAmount.zero(Usdc.NATIVE_DECIMALS), call.data)
            } catch (_: ChainException) {
                return SwapOutcome.Failed(SendFailure.NotSent, explorerUrl = null, step = index, approvalsDone = index > 0)
            }
            when (val result = sender.send(phrase, quote)) {
                is SendResult.Failed -> return SwapOutcome.Failed(result.reason, result.explorerUrl, index, approvalsDone = index > 0)
                is SendResult.Done -> {
                    var confirmed = result.confirmed
                    val last = index == plan.steps.lastIndex
                    if (!confirmed && !last) confirmed = waitUntilInBlock(result.hash)
                    if (!confirmed && !last) {
                        return SwapOutcome.Failed(SendFailure.Unknown, result.explorerUrl, index, approvalsDone = index > 0)
                    }
                    lastUrl = result.explorerUrl
                    lastConfirmed = confirmed
                }
            }
        }
        return SwapOutcome.Done(checkNotNull(lastUrl), lastConfirmed)
    }

    /**
     * The quote the swap is signed with, or null when the swap should not go ahead: the pool can't be asked, or it now
     * pays less than the minimum the person was shown. A better price raises the minimum with it; a slightly worse one
     * that is still above the shown minimum keeps the shown minimum, so the promise on the screen holds.
     */
    private suspend fun freshQuote(shown: SwapQuote): SwapQuote? {
        val fresh = try {
            quoter.quote(shown.pay, shown.amountIn)
        } catch (_: ChainException) {
            return null
        }
        if (fresh.amountOut < shown.minOut) return null
        return if (fresh.minOut > shown.minOut) shown.copy(minOut = fresh.minOut) else shown
    }

    private suspend fun waitUntilInBlock(hash: String): Boolean {
        repeat(POLLS) {
            when (runCatching { rpc.receiptStatus(hash) }.getOrNull()) {
                ReceiptStatus.Success -> return true
                ReceiptStatus.Failed -> return false
                null -> delay(POLL_MILLIS)
            }
        }
        return false
    }

    private companion object {
        const val POLLS = 20
        const val POLL_MILLIS = 500L
    }
}
