package app.gallium.wallet.feature.permissions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.AddressRiskApi
import app.gallium.wallet.core.chain.AddressRole
import app.gallium.wallet.core.chain.AllowanceReport
import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.TokenAllowance
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SendResult
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.TransactionSender
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigInteger
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A one-line message shown above the list after an action. */
sealed interface Notice {
    data object Removed : Notice

    data class Failed(val reason: SendFailure) : Notice
}

/** The server's opinion of one app (the spender of a permission), asked for only when the person taps "Check this app". */
sealed interface AppCheck {
    data object Checking : AppCheck

    data class Done(val risk: AddressRisk) : AppCheck

    data object Failed : AppCheck
}

enum class ConfirmProblem { NotEnoughForFee, Network }

sealed interface PermissionsState {
    data object Loading : PermissionsState

    data object Error : PermissionsState

    /** The network's explorer can't be queried, so permissions can't be listed there. */
    data object Unavailable : PermissionsState

    data class Loaded(
        val items: List<TokenAllowance>,
        val refreshing: Boolean = false,
        val notice: Notice? = null,
        /** Some permission may be missing: the list was cut short, or something could not be read. */
        val incomplete: Boolean = false,
    ) : PermissionsState

    /** Confirming one removal. [quote] and [preview] arrive while this is shown. */
    data class Confirm(
        val item: TokenAllowance,
        val quote: TransactionQuote? = null,
        val preview: TransactionPreview? = null,
        val problem: ConfirmProblem? = null,
    ) : PermissionsState

    data object Working : PermissionsState
}

/**
 * Lists every live ERC-20 permission of the wallet and removes them one tap at a time
 * with `approve(spender, 0)` — previewed, approved by PIN or biometrics, and sent like any payment.
 */
@HiltViewModel
class PermissionsViewModel @Inject constructor(
    seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val scanner: AllowanceScanner,
    private val planner: TransactionPlanner,
    private val previewer: TransactionPreviewer,
    private val sender: TransactionSender,
    private val history: ActivityRepository,
    private val riskApi: AddressRiskApi,
) : ViewModel() {

    val owner: EvmAddress = checkNotNull(seedVault.address()) { "No wallet" }

    val networkName: String = rpc.network.name

    private val _state = MutableStateFlow<PermissionsState>(PermissionsState.Loading)
    val state: StateFlow<PermissionsState> = _state.asStateFlow()

    /** False when this build has no server: the screen then doesn't offer "Check this app" at all. */
    val appCheckAvailable: Boolean get() = riskApi.isAvailable

    // Keyed by the spender, outside [state]: a result stays on its card when the list reloads.
    private val _appChecks = MutableStateFlow<Map<EvmAddress, AppCheck>>(emptyMap())
    val appChecks: StateFlow<Map<EvmAddress, AppCheck>> = _appChecks.asStateFlow()

    private var items: List<TokenAllowance> = emptyList()
    private var incomplete = false
    private var loading: Job? = null

    /** Permissions removed (and confirmed) here that the node may still report, with the amount they allowed. */
    private val revoked = mutableMapOf<Pair<EvmAddress, EvmAddress>, BigInteger>()

    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        val confirm = _state.value as? PermissionsState.Confirm ?: return@SigningApproval
        val quote = confirm.quote ?: return@SigningApproval
        _state.value = PermissionsState.Working
        when (val result = sender.send(phrase, quote)) {
            // The node may still report the old allowance for a moment, so hide the removed one from this reload.
            is SendResult.Done -> {
                if (result.confirmed) revoked[confirm.item.token to confirm.item.spender] = confirm.item.amount
                history.invalidate()
                load(Notice.Removed, removed = confirm.item)
            }
            is SendResult.Failed -> load(Notice.Failed(result.reason))
        }
    }

    init {
        load(notice = null)
    }

    /** Only from the list: a reload must not take the confirmation away from under the person. */
    fun refresh() {
        if (_state.value is PermissionsState.Confirm || _state.value == PermissionsState.Working) return
        load(notice = null)
    }

    fun onRemove(item: TokenAllowance) {
        // A refresh still running would replace the confirmation with the list, and "Remove" would then do nothing.
        loading?.cancel()
        _state.value = PermissionsState.Confirm(item)
        viewModelScope.launch {
            try {
                val quote = planner.quote(owner, item.token, TokenAmount.zero(Usdc.NATIVE_DECIMALS), Erc20.approve(item.spender, BigInteger.ZERO))
                if (!quote.isAffordable(rpc.nativeBalance(owner))) {
                    updateConfirm(item) { it.copy(quote = quote, problem = ConfirmProblem.NotEnoughForFee) }
                    return@launch
                }
                updateConfirm(item) { it.copy(quote = quote) }
                val preview = previewer.preview(quote)
                updateConfirm(item) { it.copy(preview = preview) }
            } catch (_: ChainException) {
                updateConfirm(item) { it.copy(problem = ConfirmProblem.Network) }
            }
        }
    }

    /**
     * Asks the server about [spender]. Only on a tap, never by itself: the server sees the address of an app the person
     * uses. A second tap while a check is running does nothing; after a failure it tries again.
     */
    fun onCheckApp(spender: EvmAddress) {
        if (!riskApi.isAvailable || _appChecks.value[spender] == AppCheck.Checking) return
        _appChecks.update { it + (spender to AppCheck.Checking) }
        viewModelScope.launch {
            val result = try {
                AppCheck.Done(riskApi.check(spender, rpc.network.chainId, AddressRole.Spender))
            } catch (_: ChainException) {
                AppCheck.Failed
            }
            _appChecks.update { it + (spender to result) }
        }
    }

    /** Back from the confirmation (or from the PIN pad) to the list. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        return when (_state.value) {
            is PermissionsState.Confirm -> {
                _state.value = PermissionsState.Loaded(items, incomplete = incomplete)
                true
            }
            PermissionsState.Working -> true
            else -> false
        }
    }

    private fun updateConfirm(item: TokenAllowance, change: (PermissionsState.Confirm) -> PermissionsState.Confirm) {
        _state.update { if (it is PermissionsState.Confirm && it.item == item) change(it) else it }
    }

    /** [removed] was just revoked: it is left out even if the node still reports the old allowance. */
    private fun load(notice: Notice?, removed: TokenAllowance? = null) {
        if (!rpc.network.explorerApiAvailable) {
            _state.value = PermissionsState.Unavailable
            return
        }
        fun List<TokenAllowance>.withoutRemoved() =
            if (removed == null) this else filterNot { it.token == removed.token && it.spender == removed.spender }

        _state.update { if (it is PermissionsState.Loaded) it.copy(refreshing = true, notice = notice) else PermissionsState.Loading }
        loading?.cancel()
        loading = viewModelScope.launch {
            _state.value = try {
                val report = scanner.scanReport(owner)
                items = hideRevoked(report).withoutRemoved()
                incomplete = !report.complete
                PermissionsState.Loaded(items, notice = notice, incomplete = incomplete)
            } catch (_: ChainException) {
                items = items.withoutRemoved()
                // What is on screen wasn't checked again, so it must not read as "nothing else is there".
                incomplete = true
                if (items.isEmpty() && removed == null) PermissionsState.Error else PermissionsState.Loaded(items, notice = notice, incomplete = incomplete)
            }
        }
    }

    /**
     * Leaves out what was just removed while the node still answers with the old amount. Once a scan no longer finds
     * it, the node has caught up, and the same app showing up again is a new permission.
     */
    private fun hideRevoked(report: AllowanceReport): List<TokenAllowance> {
        val found = report.allowances.associateBy { it.token to it.spender }
        revoked.entries.removeAll { (key, amount) ->
            val item = found[key]
            if (item != null) {
                item.amount != amount
            } else {
                report.complete || (report.circleComplete && rpc.network.assetOf(key.first) != null)
            }
        }
        return report.allowances.filterNot { (it.token to it.spender) in revoked }
    }

    override fun onCleared() = approval.clear()
}
