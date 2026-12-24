package app.gallium.wallet.feature.swap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.nowSeconds
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.swap.RateCheck
import app.gallium.wallet.core.chain.swap.RateGuard
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapPlanner
import app.gallium.wallet.core.chain.swap.SwapQuote
import app.gallium.wallet.core.chain.swap.SwapQuoter
import app.gallium.wallet.core.chain.swap.swapPartner
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ExchangeRates
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.SwapExecutor
import app.gallium.wallet.core.data.SwapOutcome
import app.gallium.wallet.core.data.holdWhilePaying
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SwapError {
    NotANumber,
    Zero,
    MoreThanBalance,

    /** Selling USDC: the amount plus the fees is more than the balance. */
    NotEnoughForFee,

    /** Selling EURC: the fees are paid in USDC, and there isn't enough of it. */
    NoUsdcForFee,
    Network,
}

sealed interface SwapStep {
    /** [balances] is null while loading. The asset to get is always the other one. */
    data class Amount(
        val pay: Asset = Asset.USDC,
        val text: String = "",
        val balances: Map<Asset, TokenAmount>? = null,
        val error: SwapError? = null,
        val working: Boolean = false,
    ) : SwapStep {
        val balance: TokenAmount? get() = balances?.get(pay)
        val get: Asset get() = checkNotNull(pay.swapPartner())
    }

    /** [check] decides whether the swap may go ahead; [dollarsPerEuro] is the reference rate behind it (null if unknown). */
    data class Review(val plan: SwapPlan, val check: RateCheck, val dollarsPerEuro: BigDecimal?) : SwapStep {
        val canSwap: Boolean get() = check == RateCheck.Ok
    }

    /** [step] is 0-based among [total] transactions. */
    data class Swapping(val step: Int, val total: Int) : SwapStep

    data class Done(val pay: Asset, val paid: TokenAmount, val get: Asset, val got: TokenAmount, val explorerUrl: String, val confirmed: Boolean) : SwapStep

    data class Failed(val reason: SendFailure, val explorerUrl: String?, val approvalsDone: Boolean) : SwapStep
}

/**
 * USDC ↔ EURC through Uniswap v4: amount → review (price, minimum, rate guard against the ECB rate) → PIN or
 * biometrics → approvals and swap, signed together → done.
 */
@HiltViewModel
class SwapViewModel @Inject constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val balances: AssetBalances,
    private val quoter: SwapQuoter,
    private val planner: SwapPlanner,
    private val executor: SwapExecutor,
    private val rates: ExchangeRates,
    private val history: ActivityRepository,
) : ViewModel() {

    private val _step = MutableStateFlow<SwapStep>(SwapStep.Amount())
    val step: StateFlow<SwapStep> = _step.asStateFlow()

    val networkName: String get() = rpc.network.name
    val isTestnet: Boolean get() = rpc.network.isTestnet

    val owner: EvmAddress by lazy { checkNotNull(seedVault.address()) { "No wallet" } }

    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        val review = _step.value as? SwapStep.Review ?: return@SigningApproval
        if (!review.canSwap) return@SigningApproval
        val total = review.plan.steps.size
        _step.value = SwapStep.Swapping(0, total)
        val quote = review.plan.quote
        // Once the first approval is signed the steps belong together: leaving the screen (Back works while swapping)
        // must not stop after the approvals and drop the swap, nor skip refreshing the history after it.
        val outcome = withContext(NonCancellable) {
            executor.execute(phrase, owner, review.plan, onStep = { _step.value = SwapStep.Swapping(it, total) })
                .also { history.invalidate() }
        }
        _step.value = when (outcome) {
            is SwapOutcome.Done -> SwapStep.Done(quote.pay, quote.amountIn, quote.get, quote.amountOut, outcome.explorerUrl, outcome.confirmed)
            is SwapOutcome.Failed -> SwapStep.Failed(outcome.reason, outcome.explorerUrl, outcome.approvalsDone)
        }
    }

    init {
        viewModelScope.holdWhilePaying(_step.map { it is SwapStep.Swapping })
        loadBalances()
    }

    fun onPaySelected(asset: Asset) {
        val current = _step.value as? SwapStep.Amount ?: return
        if (current.working || asset == current.pay || asset.swapPartner() == null) return
        _step.value = current.copy(pay = asset, text = "", error = null)
    }

    fun onChange(text: String) {
        update { it.copy(text = text, error = null) }
    }

    fun onMax() {
        val current = _step.value as? SwapStep.Amount ?: return
        val balance = current.balance ?: return
        if (current.pay != Asset.USDC) {
            update { it.copy(text = current.pay.plainText(balance), error = null) }
            return
        }
        update { it.copy(working = true, error = null) }
        viewModelScope.launch {
            try {
                // Keep what every step could cost; the rest can go.
                val rest = (balance.units - planner.maxFee().units).max(java.math.BigInteger.ZERO)
                val max = TokenAmount(rest, balance.decimals)
                update { it.copy(text = Asset.USDC.plainText(max), working = false, error = if (max.isZero) SwapError.NotEnoughForFee else null) }
            } catch (_: ChainException) {
                update { it.copy(working = false, error = SwapError.Network) }
            }
        }
    }

    fun onContinue() {
        val current = _step.value as? SwapStep.Amount ?: return
        if (current.working) return
        val balance = current.balance ?: return
        if (current.balances?.get(Asset.USDC) == null) return
        val amount = current.pay.parse(current.text)
        val error = when {
            amount == null -> SwapError.NotANumber
            amount.isZero -> SwapError.Zero
            amount > balance -> SwapError.MoreThanBalance
            else -> null
        }
        if (error != null || amount == null) {
            update { it.copy(error = error) }
            return
        }
        update { it.copy(working = true, error = null) }
        viewModelScope.launch {
            try {
                // The balance may have changed since the step opened: judge against the node's now.
                val fresh = balances.of(owner)
                lastBalances = fresh
                update { it.copy(balances = fresh) }
                val usdc = fresh[Asset.USDC] ?: Asset.USDC.zero()
                if (amount > (fresh[current.pay] ?: current.pay.zero())) {
                    update { it.copy(working = false, error = SwapError.MoreThanBalance) }
                    return@launch
                }
                val quote = quoter.quote(current.pay, amount)
                val dollarsPerEuro = runCatching { rates.eurUsd() }.getOrNull()
                val plan = planner.plan(owner, quote, rpc.nowSeconds())
                // USDC sold also has to leave room for the fees; EURC sold only needs USDC for the fees.
                val needed = if (current.pay == Asset.USDC) amount + plan.feeCeiling else plan.feeCeiling
                if (usdc < needed) {
                    val failure = if (current.pay == Asset.USDC) SwapError.NotEnoughForFee else SwapError.NoUsdcForFee
                    update { it.copy(working = false, error = failure) }
                    return@launch
                }
                _step.value = SwapStep.Review(plan, RateGuard.check(quote, dollarsPerEuro, smallSwap(current.pay, amount)), dollarsPerEuro)
            } catch (_: ChainException) {
                update { it.copy(working = false, error = SwapError.Network) }
            } catch (_: IllegalArgumentException) {
                // Below the pool's smallest unit (a millionth): nothing to swap.
                update { it.copy(working = false, error = SwapError.Zero) }
            }
        }
    }

    /**
     * What the pool pays for a small swap of the same asset, to tell whether [amount] is itself pushing the price down.
     * Null when [amount] is that small already, or the pool can't be asked (the ECB check still runs then).
     */
    private suspend fun smallSwap(pay: Asset, amount: TokenAmount): SwapQuote? {
        val small = pay.parse(RateGuard.SMALL_SWAP_UNITS) ?: return null
        if (amount <= small) return null
        return try {
            quoter.quote(pay, small)
        } catch (_: ChainException) {
            null
        }
    }

    /** System back. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        when (val current = _step.value) {
            is SwapStep.Amount -> return false
            is SwapStep.Review -> {
                val quote = current.plan.quote
                _step.value = SwapStep.Amount(quote.pay, quote.pay.plainText(quote.amountIn), balancesOrNull())
                loadBalances()
            }
            // Leaving is allowed: the swap carries on without the screen (see the approval above), and its result
            // shows up in the history. A stalled network must not trap the person on a spinner.
            is SwapStep.Swapping, is SwapStep.Done, is SwapStep.Failed -> return false
        }
        return true
    }

    private var lastBalances: Map<Asset, TokenAmount>? = null

    private fun balancesOrNull() = lastBalances

    private fun loadBalances() {
        viewModelScope.launch {
            try {
                val all = balances.of(owner)
                lastBalances = all
                update { it.copy(balances = all) }
            } catch (_: ChainException) {
                update { it.copy(error = SwapError.Network) }
            }
        }
    }

    private fun update(change: (SwapStep.Amount) -> SwapStep.Amount) {
        _step.update { if (it is SwapStep.Amount) change(it) else it }
    }

    override fun onCleared() = approval.clear()
}
