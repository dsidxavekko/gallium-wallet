package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.Fees
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import javax.inject.Inject

/** One transaction of a swap. Approvals are exact amounts: nothing unlimited is left behind. */
sealed interface SwapStep {
    /** `approve(Permit2, amount)` on the token being sold. */
    data class ApprovePermit2(val token: EvmAddress, val amount: BigInteger) : SwapStep

    /** `Permit2.approve(token, router, amount, expiration)`: lets the router pull it, for [SwapPlanner.ALLOWANCE_LIFETIME_SECONDS]. */
    data class ApproveRouter(val token: EvmAddress, val amount: BigInteger) : SwapStep

    data object Swap : SwapStep
}

/** The transactions a swap needs, in order, and the most their fees can add up to (approvals and swap together). */
data class SwapPlan(val quote: SwapQuote, val steps: List<SwapStep>, val feeCeiling: TokenAmount)

/** Where a step goes and what it carries. */
class StepCall(val to: EvmAddress, val data: ByteArray)

/** Works out which approvals a swap still needs, and builds each step's call. */
class SwapPlanner @Inject constructor(private val rpc: ChainRpc) {

    private val contracts get() = checkNotNull(rpc.network.swap) { "No swap on ${rpc.network.name}" }

    suspend fun plan(owner: EvmAddress, quote: SwapQuote, nowSeconds: Long): SwapPlan {
        val token = rpc.network.tokenOf(quote.pay)
        val units = SwapQuoter.poolUnits(quote.pay, quote.amountIn)
        val steps = ArrayList<SwapStep>()

        val tokenAllowance = Abi.uint(rpc.call(token, Erc20.allowance(owner, contracts.permit2)).word(0))
        // Permit2's ERC-20 allowance is shared with every other app that uses Permit2. `approve` sets it outright, so
        // what is already there is kept on top of this swap's amount: the swap takes its part, the rest stays as it was.
        if (tokenAllowance < units) steps += SwapStep.ApprovePermit2(token, tokenAllowance + units)

        val permit = rpc.call(contracts.permit2, SwapCalls.permit2Allowance(owner, token, contracts.router))
        val amount = Abi.uint(permit.word(0))
        val expiration = Abi.uint(permit.word(1))
        if (amount < units || expiration <= BigInteger.valueOf(nowSeconds + MIN_REMAINING_SECONDS)) {
            steps += SwapStep.ApproveRouter(token, units)
        }
        steps += SwapStep.Swap

        val gas = steps.fold(BigInteger.ZERO) { sum, step -> sum + if (step == SwapStep.Swap) SWAP_GAS else APPROVE_GAS }
        return SwapPlan(quote, steps, Fees.of(gas, rpc.feeSuggestion().maxFeePerGas))
    }

    /** The most a swap with every step can cost in fees: what "Max" in USDC leaves behind. */
    suspend fun maxFee(): TokenAmount =
        Fees.of(APPROVE_GAS * BigInteger.valueOf(2) + SWAP_GAS, rpc.feeSuggestion().maxFeePerGas)

    /** The call for [step]. Called right before signing, so deadlines count from that moment. */
    fun callFor(step: SwapStep, quote: SwapQuote, nowSeconds: Long): StepCall {
        val pool = PoolKey.usdcEurc(rpc.network.eurc)
        return when (step) {
            is SwapStep.ApprovePermit2 -> StepCall(step.token, Erc20.approve(contracts.permit2, step.amount))
            is SwapStep.ApproveRouter -> StepCall(
                contracts.permit2,
                SwapCalls.permit2Approve(step.token, contracts.router, step.amount, nowSeconds + ALLOWANCE_LIFETIME_SECONDS),
            )
            SwapStep.Swap -> StepCall(
                contracts.router,
                SwapCalls.swap(
                    pool,
                    selling = rpc.network.tokenOf(quote.pay),
                    amountIn = SwapQuoter.poolUnits(quote.pay, quote.amountIn),
                    minOut = SwapQuoter.poolUnits(quote.get, quote.minOut),
                    deadline = nowSeconds + SWAP_DEADLINE_SECONDS,
                ),
            )
        }
    }

    /** One 32-byte word of a call's answer; a short answer is a broken (or hostile) node, not a crash. */
    private fun ByteArray.word(index: Int): ByteArray {
        if (size < (index + 1) * Abi.WORD) throw ChainException("Unexpected answer from the network")
        return copyOfRange(index * Abi.WORD, (index + 1) * Abi.WORD)
    }

    companion object {
        /** The router's permission to pull the token lasts this long, then it expires on its own. */
        const val ALLOWANCE_LIFETIME_SECONDS = 30 * 60L

        /** An existing router permission with less than this left is renewed. */
        const val MIN_REMAINING_SECONDS = 10 * 60L

        /**
         * The swap is refused if it isn't in a block within this time. It is signed right before it is sent and
         * Arc confirms in under a second, so a minute is plenty; a longer window only helps someone holding it back.
         */
        const val SWAP_DEADLINE_SECONDS = 60L

        // Ceilings for the fee shown before anything is signed (a real swap uses far less).
        val APPROVE_GAS: BigInteger = BigInteger.valueOf(120_000)
        val SWAP_GAS: BigInteger = BigInteger.valueOf(600_000)
    }
}
