package app.gallium.wallet.feature.tokens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.TokenInspector
import app.gallium.wallet.core.chain.TokenReport
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.TokenVisibility
import app.gallium.wallet.core.scan.PaymentQr
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EntryProblem { BadFormat, BadChecksum, NoAddressInCode }

sealed interface TokenCheckState {
    /** Typing or pasting a token address (Settings → Check a token). */
    data class Entry(val text: String = "", val problem: EntryProblem? = null) : TokenCheckState

    data class Checking(val token: EvmAddress) : TokenCheckState

    data class Done(val report: TokenReport) : TokenCheckState

    data class Failed(val token: EvmAddress) : TokenCheckState
}

/**
 * "Is this token safe?". Opened with a token (from an activity or a transfer) it checks it right away;
 * opened without one it first asks for the address.
 */
@HiltViewModel
class TokenCheckViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val inspector: TokenInspector,
    private val seedVault: SeedVault,
    network: ArcNetwork,
    private val visibility: TokenVisibility,
) : ViewModel() {

    private val given: EvmAddress? = savedState.get<String>(TOKEN_ARG)?.let { runCatching { EvmAddress.fromAnyCase(it) }.getOrNull() }

    /** True when opened for one token: Back then leaves the screen instead of returning to the address field. */
    val openedForToken: Boolean = given != null

    private val explorerBase = network.explorerUrl

    private val _state = MutableStateFlow<TokenCheckState>(given?.let { TokenCheckState.Checking(it) } ?: TokenCheckState.Entry())
    val state: StateFlow<TokenCheckState> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * Opened from the asset list: whether the token is now hidden there (null otherwise — no Hide/Show button).
     * Hiding a token only tidies the list; it stays in the wallet.
     */
    private val _hidden = MutableStateFlow(savedState.get<String>(HIDDEN_ARG)?.toBooleanStrictOrNull()?.takeIf { given != null })
    val hidden: StateFlow<Boolean?> = _hidden.asStateFlow()

    fun toggleHidden() {
        val token = given ?: return
        val now = _hidden.value ?: return
        _hidden.value = !now
        viewModelScope.launch { visibility.setHidden(token, !now) }
    }

    init {
        given?.let(::check)
    }

    fun explorerUrl(token: EvmAddress) = "$explorerBase/token/${token.checksummed}"

    fun onTextChanged(text: String) = _state.update { (it as? TokenCheckState.Entry)?.copy(text = text, problem = null) ?: it }

    fun onScanned(text: String) {
        val parsed = PaymentQr.parse(text)
        // In an EIP-681 token link the token is the contract; otherwise take the one address in the code.
        val address = parsed?.token ?: parsed?.address
        _state.value = if (address == null) {
            TokenCheckState.Entry(problem = EntryProblem.NoAddressInCode)
        } else {
            TokenCheckState.Entry(text = address)
        }
    }

    fun submit() {
        val entry = _state.value as? TokenCheckState.Entry ?: return
        when (val result = Eip55.check(entry.text.trim())) {
            Eip55.Result.BadFormat -> _state.value = entry.copy(problem = EntryProblem.BadFormat)
            Eip55.Result.BadChecksum -> _state.value = entry.copy(problem = EntryProblem.BadChecksum)
            is Eip55.Result.Valid -> check(result.address)
        }
    }

    fun retry() {
        (_state.value as? TokenCheckState.Failed)?.let { check(it.token) }
    }

    /** Back inside the screen: from a report to the address field. False when the screen itself should close. */
    fun back(): Boolean {
        // The running check stops either way: when the screen closes too.
        job?.cancel()
        if (openedForToken || _state.value is TokenCheckState.Entry) return false
        val token = when (val s = _state.value) {
            is TokenCheckState.Done -> s.report.token
            is TokenCheckState.Checking -> s.token
            is TokenCheckState.Failed -> s.token
            is TokenCheckState.Entry -> null
        }
        _state.value = TokenCheckState.Entry(text = token?.checksummed.orEmpty())
        return true
    }

    private fun check(token: EvmAddress) {
        job?.cancel()
        _state.value = TokenCheckState.Checking(token)
        job = viewModelScope.launch {
            _state.value = try {
                TokenCheckState.Done(inspector.inspect(token, holder = seedVault.address()))
            } catch (_: ChainException) {
                TokenCheckState.Failed(token)
            }
        }
    }

    companion object {
        const val TOKEN_ARG = "token"
        const val HIDDEN_ARG = "hidden"
    }
}
