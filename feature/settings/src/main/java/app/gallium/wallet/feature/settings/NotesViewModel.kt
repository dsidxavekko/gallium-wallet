package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.NoteKey
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SendResult
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.TransactionSender
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class NotesProblem { NotEnoughForFee, Network }

sealed interface NotesState {
    data object Checking : NotesState

    /** The key is already readable from the chain: people can send this wallet notes. */
    data object On : NotesState

    /** The network's explorer can't be queried, so nobody could find the key there either. */
    data object Unavailable : NotesState

    /** The wallet has never signed anything we can read. [failure] is the result of an attempt to change that. */
    data class Off(val failure: SendFailure? = null, val couldNotCheck: Boolean = false) : NotesState

    /** Confirming the one transaction that turns notes on. [quote] arrives while this is shown. */
    data class Confirm(val quote: TransactionQuote? = null, val problem: NotesProblem? = null) : NotesState

    data object Working : NotesState
}

/**
 * Turns on notes for this wallet. A sender finds the key a note is encrypted to by recovering it from a transaction
 * this wallet signed (see [NoteRecipients]). A wallet that has only ever received money has signed nothing, so nobody
 * can write to it. Turning notes on makes the wallet sign one empty payment to itself: it costs a fraction of a cent,
 * and from then on the key can be read from the chain. It is approved by PIN or biometrics and sent like any payment.
 */
@HiltViewModel
class NotesViewModel @Inject constructor(
    seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val recipients: NoteRecipients,
    private val planner: TransactionPlanner,
    private val sender: TransactionSender,
    private val history: ActivityRepository,
    private val settings: AppSettings,
    val network: ArcNetwork,
) : ViewModel() {

    val owner: EvmAddress = checkNotNull(seedVault.address()) { "No wallet" }

    private val _state = MutableStateFlow<NotesState>(NotesState.Checking)
    val state: StateFlow<NotesState> = _state.asStateFlow()

    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        val quote = (_state.value as? NotesState.Confirm)?.quote ?: return@SigningApproval
        _state.value = NotesState.Working
        when (val result = sender.send(phrase, quote)) {
            is SendResult.Done -> {
                history.invalidate()
                settings.markNotesCardDone()
                _state.value = NotesState.On
                // The key is published now: kept on the device, so it isn't looked for (and paid for) again.
                recipients.remember(owner, result.hash)
            }
            is SendResult.Failed -> _state.value = NotesState.Off(failure = result.reason)
        }
    }

    init {
        check()
    }

    /** Looks the key up again. */
    fun check() {
        if (!network.explorerApiAvailable) {
            _state.value = NotesState.Unavailable
            return
        }
        _state.value = NotesState.Checking
        viewModelScope.launch {
            _state.value = when (recipients.keyOf(owner)) {
                is NoteKey.Ready -> {
                    // Nothing left to offer on Home.
                    settings.markNotesCardDone()
                    NotesState.On
                }
                NoteKey.NotYet -> NotesState.Off()
                NoteKey.Unavailable -> NotesState.Off(couldNotCheck = true)
            }
        }
    }

    /** Prices the payment to yourself and asks for confirmation. */
    fun onTurnOn() {
        _state.value = NotesState.Confirm()
        viewModelScope.launch {
            try {
                val quote = planner.quote(owner, owner, TokenAmount.zero(Usdc.NATIVE_DECIMALS))
                if (!quote.isAffordable(rpc.nativeBalance(owner))) {
                    updateConfirm { it.copy(problem = NotesProblem.NotEnoughForFee) }
                } else {
                    updateConfirm { it.copy(quote = quote) }
                }
            } catch (_: ChainException) {
                updateConfirm { it.copy(problem = NotesProblem.Network) }
            }
        }
    }

    /** Back from the confirmation (or from the PIN pad). Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        return when (_state.value) {
            is NotesState.Confirm -> {
                _state.value = NotesState.Off()
                true
            }
            // Nothing is cancelled once the payment is on its way.
            NotesState.Working -> true
            else -> false
        }
    }

    private fun updateConfirm(change: (NotesState.Confirm) -> NotesState.Confirm) {
        _state.update { if (it is NotesState.Confirm) change(it) else it }
    }

    override fun onCleared() = approval.clear()
}
