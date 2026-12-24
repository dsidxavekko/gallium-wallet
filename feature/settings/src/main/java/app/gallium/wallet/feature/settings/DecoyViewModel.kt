package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.PinBuffer
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the decoy screen just did, shown once on the overview. */
enum class DecoyNotice { PinChanged, Removed, Failed }

/** What a PIN is being asked for. */
enum class DecoyPurpose { Create, ChangePin, Remove }

/** Which PIN a [DecoyStep.CheckPin] asks for. */
enum class DecoyPinKind { Real, OldDecoy }

sealed interface DecoyStep {
    /** The entry screen: [address] is the decoy's address once it exists; null means none is set up. */
    data class Overview(
        val address: EvmAddress? = null,
        val notice: DecoyNotice? = null,
        val confirmRemove: Boolean = false,
        /** A decoy from an older version of the app was deleted when the wallets moved to the new PIN vault. */
        val setupAgain: Boolean = false,
    ) : DecoyStep

    /** What the decoy is and what it changes, before anything is made. */
    data object Intro : DecoyStep

    data class CheckPin(
        val purpose: DecoyPurpose,
        val kind: DecoyPinKind,
        val entered: Int = 0,
        val wrongTriesLeft: Int? = null,
        val lockedOut: Boolean = false,
    ) : DecoyStep

    /** [weak], [mismatch] and [taken] are the reasons the last try was refused. */
    data class NewPin(
        val entered: Int = 0,
        val weak: Boolean = false,
        val mismatch: Boolean = false,
        val taken: Boolean = false,
    ) : DecoyStep

    data class ConfirmPin(val entered: Int = 0) : DecoyStep

    /** The new decoy phrase, shown once. */
    data class ShowPhrase(val words: List<String>) : DecoyStep {
        /** No words: a step must never end up in a log or a crash report. */
        override fun toString(): String = "ShowPhrase(words=${words.size})"
    }

    data class Done(val address: EvmAddress) : DecoyStep

    data object Working : DecoyStep
}

/**
 * Settings → Decoy wallet: set up, change the PIN of, or remove the second wallet that opens with its own PIN.
 *
 * PINs live only in [PinBuffer]s and short-lived char arrays, wiped as soon as they are used or the person backs out.
 * The new phrase lives only here until the decoy is saved (or the flow is left), then the reference is dropped.
 * Locking the app leaves the flow. The vault is always handed copies of the PINs, so wiping these can never change what
 * a call still running reads.
 */
@HiltViewModel
class DecoyViewModel internal constructor(
    private val vault: SeedVault,
    private val decoy: DecoyWallet,
    private val walletFactory: HdWalletFactory,
    private val io: CoroutineDispatcher,
    locked: Flow<Boolean> = emptyFlow(),
) : ViewModel() {

    @Inject constructor(vault: SeedVault, decoy: DecoyWallet, walletFactory: HdWalletFactory, appLock: AppLock) :
        this(vault, decoy, walletFactory, Dispatchers.IO, appLock.locked)

    private val _step = MutableStateFlow<DecoyStep>(overview())
    val step: StateFlow<DecoyStep> = _step.asStateFlow()

    private val pin = PinBuffer(PinRules.LENGTH)
    private var purpose = DecoyPurpose.Create

    /** The checked real PIN, kept until the operation is done. */
    private var realPin: CharArray? = null
    private var oldDecoyPin: CharArray? = null

    /** The new decoy PIN between "choose" and "again". */
    private var newPin: CharArray? = null
    private var phrase: SeedPhrase? = null
    private var checking = false

    /** Bumped whenever the flow is left, so that a check still running then changes nothing when it finishes. */
    private var session = 0

    init {
        viewModelScope.launch { locked.collect { if (it) onLocked() } }
    }

    private fun onLocked() {
        val step = _step.value
        wipe()
        // Something already being saved or removed finishes and shows how it went.
        if (step != DecoyStep.Working) _step.value = overview()
    }

    private fun overview(notice: DecoyNotice? = null) =
        DecoyStep.Overview(
            address = if (decoy.hasDecoy()) decoy.decoyAddress() else null,
            notice = notice,
            setupAgain = decoy.decoyNeedsSetupAgain(),
        )

    /** "Set up": from the overview of a missing decoy to the explanation. */
    fun onStart() {
        val overview = _step.value as? DecoyStep.Overview ?: return
        if (overview.address != null) return
        _step.value = DecoyStep.Intro
    }

    fun onIntroContinue() {
        if (_step.value != DecoyStep.Intro) return
        askRealPin(DecoyPurpose.Create)
    }

    fun onChangePin() {
        if (_step.value is DecoyStep.Overview) askRealPin(DecoyPurpose.ChangePin)
    }

    fun onRemove() {
        val overview = _step.value as? DecoyStep.Overview ?: return
        _step.value = overview.copy(confirmRemove = true, notice = null)
    }

    fun onRemoveDismissed() {
        val overview = _step.value as? DecoyStep.Overview ?: return
        _step.value = overview.copy(confirmRemove = false)
    }

    fun onRemoveConfirmed() {
        if ((_step.value as? DecoyStep.Overview)?.confirmRemove != true) return
        askRealPin(DecoyPurpose.Remove)
    }

    private fun askRealPin(forPurpose: DecoyPurpose) {
        wipe()
        purpose = forPurpose
        _step.value = DecoyStep.CheckPin(forPurpose, DecoyPinKind.Real)
    }

    fun onDigit(digit: Char) {
        if (checking) return
        when (val current = _step.value) {
            is DecoyStep.CheckPin -> {
                if (current.lockedOut) return
                pin.append(digit)
                _step.value = current.copy(entered = pin.size)
                if (pin.isFull) onCheckPinTyped(current)
            }
            is DecoyStep.NewPin -> {
                pin.append(digit)
                _step.value = DecoyStep.NewPin(entered = pin.size)
                if (pin.isFull) onNewPinTyped()
            }
            is DecoyStep.ConfirmPin -> {
                pin.append(digit)
                _step.value = DecoyStep.ConfirmPin(entered = pin.size)
                if (pin.isFull) onConfirmTyped()
            }
            else -> Unit
        }
    }

    fun onBackspace() {
        if (checking) return
        pin.backspace()
        _step.value = when (val current = _step.value) {
            is DecoyStep.CheckPin -> current.copy(entered = pin.size)
            is DecoyStep.NewPin -> current.copy(entered = pin.size)
            is DecoyStep.ConfirmPin -> current.copy(entered = pin.size)
            else -> current
        }
    }

    private fun onCheckPinTyped(current: DecoyStep.CheckPin) {
        val typed = pin.copy()
        pin.clear()
        when (current.kind) {
            // The old decoy PIN can only be checked together with the new one, when the PIN is changed.
            DecoyPinKind.OldDecoy -> {
                oldDecoyPin = typed
                _step.value = DecoyStep.NewPin()
            }
            DecoyPinKind.Real -> verifyReal(current, typed)
        }
    }

    private fun verifyReal(current: DecoyStep.CheckPin, typed: CharArray) {
        checking = true
        val started = session
        viewModelScope.launch {
            val result = try {
                withContext(io) { vault.verifyPin(typed) }
            } catch (e: CancellationException) {
                typed.fill('\u0000')
                throw e
            } catch (_: Exception) {
                null
            } finally {
                checking = false
            }
            if (session != started) {
                typed.fill('\u0000')
                return@launch
            }
            when (result) {
                is PinCheck.Ok -> {
                    realPin = typed
                    when (current.purpose) {
                        DecoyPurpose.Create -> _step.value = DecoyStep.NewPin()
                        DecoyPurpose.ChangePin -> _step.value = DecoyStep.CheckPin(current.purpose, DecoyPinKind.OldDecoy)
                        DecoyPurpose.Remove -> remove()
                    }
                }
                is PinCheck.Wrong -> {
                    typed.fill('\u0000')
                    _step.value = current.copy(entered = 0, wrongTriesLeft = result.freeAttemptsLeft)
                }
                is PinCheck.LockedOut -> {
                    typed.fill('\u0000')
                    _step.value = current.copy(entered = 0, wrongTriesLeft = null, lockedOut = true)
                    reopenPadAfter(result.retryInMillis)
                }
                null -> fail()
            }
        }
    }

    /** The pad is off during a pause; it comes back on its own when the pause is over. */
    private fun reopenPadAfter(millis: Long) {
        val started = session
        viewModelScope.launch {
            delay(millis)
            if (session != started) return@launch
            _step.update { if (it is DecoyStep.CheckPin) it.copy(lockedOut = false) else it }
        }
    }

    private fun onNewPinTyped() {
        val typed = pin.copy()
        pin.clear()
        if (PinRules.isWeak(typed)) {
            typed.fill('\u0000')
            _step.value = DecoyStep.NewPin(weak = true)
            return
        }
        // The real PIN is in hand, so a decoy PIN equal to it is caught here: the vault only knows the decoy's PIN
        // while no decoy exists yet.
        val real = realPin
        val old = oldDecoyPin
        if (real == null || real.contentEquals(typed) || (old != null && old.contentEquals(typed))) {
            typed.fill('\u0000')
            _step.value = DecoyStep.NewPin(taken = true)
            return
        }
        newPin = typed
        _step.value = DecoyStep.ConfirmPin()
    }

    private fun onConfirmTyped() {
        val again = pin.copy()
        pin.clear()
        val first = newPin
        val same = first != null && first.contentEquals(again)
        again.fill('\u0000')
        if (!same) {
            first?.fill('\u0000')
            newPin = null
            _step.value = DecoyStep.NewPin(mismatch = true)
            return
        }
        when (purpose) {
            DecoyPurpose.Create -> {
                val fresh = walletFactory.generate(12)
                phrase = fresh
                _step.value = DecoyStep.ShowPhrase(fresh.words)
            }
            DecoyPurpose.ChangePin -> changePin()
            DecoyPurpose.Remove -> fail()
        }
    }

    /** The phrase was written down: save the decoy wallet. */
    fun onPhraseWrittenDown() {
        if (_step.value !is DecoyStep.ShowPhrase) return
        val fresh = phrase
        val real = realPin
        val decoyPin = newPin
        if (fresh == null || real == null || decoyPin == null) return fail()
        _step.value = DecoyStep.Working
        // Copies of its own: leaving the screen (or a rotation) wipes the fields while the vault is still saving.
        val ownReal = real.copyOf()
        val ownDecoy = decoyPin.copyOf()
        viewModelScope.launch {
            val address = try {
                walletFactory.address(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val result = try {
                if (address == null) null else withContext(io) { decoy.createDecoy(fresh, address, ownReal, ownDecoy) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                ownReal.fill('\u0000')
                ownDecoy.fill('\u0000')
            }
            wipe()
            _step.value = if (result is PinCheck.Ok && address != null) DecoyStep.Done(address) else overview(DecoyNotice.Failed)
        }
    }

    private fun changePin() {
        val real = realPin
        val old = oldDecoyPin
        val new = newPin
        if (real == null || old == null || new == null) return fail()
        _step.value = DecoyStep.Working
        val ownReal = real.copyOf()
        val ownOld = old.copyOf()
        val ownNew = new.copyOf()
        val started = session
        viewModelScope.launch {
            val result = try {
                withContext(io) { decoy.changeDecoyPin(ownReal, ownOld, ownNew) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                ownReal.fill('\u0000')
                ownOld.fill('\u0000')
                ownNew.fill('\u0000')
            }
            // Locked meanwhile: the real PIN is gone, so there is nothing to ask again.
            if (session != started && result !is PinCheck.Ok) {
                fail()
                return@launch
            }
            when (result) {
                is PinCheck.Ok -> {
                    wipe()
                    _step.value = overview(DecoyNotice.PinChanged)
                }
                // The real PIN was checked a moment ago, so the one that failed is the old decoy PIN: ask for it again.
                is PinCheck.Wrong -> askOldDecoyAgain(wrongTriesLeft = result.freeAttemptsLeft, lockedOut = false)
                is PinCheck.LockedOut -> {
                    askOldDecoyAgain(wrongTriesLeft = null, lockedOut = true)
                    reopenPadAfter(result.retryInMillis)
                }
                null -> fail()
            }
        }
    }

    private fun askOldDecoyAgain(wrongTriesLeft: Int?, lockedOut: Boolean) {
        oldDecoyPin?.fill('\u0000')
        oldDecoyPin = null
        newPin?.fill('\u0000')
        newPin = null
        _step.value = DecoyStep.CheckPin(
            DecoyPurpose.ChangePin,
            DecoyPinKind.OldDecoy,
            wrongTriesLeft = wrongTriesLeft,
            lockedOut = lockedOut,
        )
    }

    private fun remove() {
        val real = realPin ?: return fail()
        _step.value = DecoyStep.Working
        val ownReal = real.copyOf()
        viewModelScope.launch {
            val result = try {
                withContext(io) { decoy.removeDecoy(ownReal) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                ownReal.fill('\u0000')
            }
            wipe()
            _step.value = overview(if (result is PinCheck.Ok) DecoyNotice.Removed else DecoyNotice.Failed)
        }
    }

    /** From the "ready" screen back to the overview. */
    fun onDone() {
        if (_step.value is DecoyStep.Done) _step.value = overview()
    }

    private fun fail() {
        wipe()
        _step.value = overview(DecoyNotice.Failed)
    }

    /** System back. False when the screen should close. */
    fun onBack(): Boolean {
        when (_step.value) {
            is DecoyStep.Overview -> return false
            DecoyStep.Working -> Unit
            is DecoyStep.Done -> onDone()
            else -> {
                wipe()
                _step.value = overview()
            }
        }
        return true
    }

    /** Wipes every PIN and drops the phrase. */
    private fun wipe() {
        session++
        pin.clear()
        realPin?.fill('\u0000')
        realPin = null
        oldDecoyPin?.fill('\u0000')
        oldDecoyPin = null
        newPin?.fill('\u0000')
        newPin = null
        phrase = null
    }

    override fun onCleared() = wipe()
}
