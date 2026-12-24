package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.nowSeconds
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapPlanner
import app.gallium.wallet.core.chain.swap.SwapQuote
import app.gallium.wallet.core.chain.swap.SwapQuoter
import app.gallium.wallet.core.chain.swap.SwapStep
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import java.math.BigInteger
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

sealed interface SwapOutcome {
    /** The swap itself is in a block (or accepted, if [confirmed] is false). */
    data class Done(val explorerUrl: String, val confirmed: Boolean) : SwapOutcome

    /**
     * Stopped at [step] (0-based). [approvalsDone] is true when earlier steps went through: the money is untouched,
     * but their permissions stay. The router's one expires by itself; the token's `approve` to Permit2 has no expiry
     * and stays until it is used or removed.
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
 *
 * The fees are held to the review too: a step is not signed once the most the steps can cost would pass
 * [SwapPlan.feeCeiling].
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
        var maxFees = BigInteger.ZERO
        var nextNonce: BigInteger? = null
        plan.steps.forEachIndexed { index, step ->
            onStep(index)
            fun notSent() = SwapOutcome.Failed(SendFailure.NotSent, explorerUrl = null, step = index, approvalsDone = index > 0)
            val quoteForStep = if (step == SwapStep.Swap) freshQuote(plan.quote) ?: return notSent() else plan.quote
            // Fails here if the price moved past the minimum, or an approval is missing: nothing was sent.
            val quote = price(owner, step, quoteForStep, nextNonce, nowSeconds) ?: return notSent()
            // Fees went up since the review: the person agreed to at most what was shown there.
            maxFees += quote.maxFee.units
            if (maxFees > plan.feeCeiling.units) return notSent()
            when (val result = sender.send(phrase, quote)) {
                is SendResult.Failed -> return SwapOutcome.Failed(result.reason, result.explorerUrl, index, approvalsDone = index > 0)
                is SendResult.Done -> {
                    var confirmed = result.confirmed
                    if (!confirmed && index != plan.steps.lastIndex) {
                        val failure = when (waitForBlock(result.hash)) {
                            ReceiptStatus.Success -> null
                            ReceiptStatus.Failed -> SendFailure.Reverted
                            null -> SendFailure.Unknown
                        }
                        if (failure != null) return SwapOutcome.Failed(failure, result.explorerUrl, index, approvalsDone = index > 0)
                        confirmed = true
                    }
                    lastUrl = result.explorerUrl
                    lastConfirmed = confirmed
                    nextNonce = quote.nonce + BigInteger.ONE
                }
            }
        }
        return SwapOutcome.Done(checkNotNull(lastUrl), lastConfirmed)
    }

    /**
     * The transaction for [step], or null if it can't be priced. [nextNonce] is set once an earlier step is in a block:
     * the node asked now may be a block behind that one, so pricing is tried again for a moment, and a nonce it still
     * reports as free although that step spent it is not used.
     */
    private suspend fun price(
        owner: EvmAddress,
        step: SwapStep,
        quote: SwapQuote,
        nextNonce: BigInteger?,
        nowSeconds: (suspend () -> Long)?,
    ): TransactionQuote? {
        var attempt = 1
        while (true) {
            try {
                // Built inside the loop, so the deadline counts from the attempt that gets signed.
                val call = swaps.callFor(step, quote, nowSeconds?.invoke() ?: rpc.nowSeconds())
                val priced = planner.quote(owner, call.to, TokenAmount.zero(Usdc.NATIVE_DECIMALS), call.data)
                return if (nextNonce == null || priced.nonce >= nextNonce) priced else priced.withNonce(nextNonce)
            } catch (_: ChainException) {
                if (nextNonce == null || attempt++ >= PRICING_ATTEMPTS) return null
                delay(POLL_MILLIS)
            }
        }
    }

    private fun TransactionQuote.withNonce(nonce: BigInteger) =
        TransactionQuote(chainId, from, to, value, data, nonce, gasLimit, fees)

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

    /** How the transaction ended, or null if it isn't in a block after all the polls. */
    private suspend fun waitForBlock(hash: String): ReceiptStatus? {
        repeat(POLLS) {
            val status = try {
                rpc.receiptStatus(hash)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (status != null) return status
            delay(POLL_MILLIS)
        }
        return null
    }

    private companion object {
        const val POLLS = 20
        const val POLL_MILLIS = 500L
        const val PRICING_ATTEMPTS = 5
    }
}
