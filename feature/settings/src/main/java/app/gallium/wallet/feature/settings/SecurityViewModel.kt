package app.gallium.wallet.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.NewPinCheck
import app.gallium.wallet.core.data.PinBuffer
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.canUseStrongBiometrics
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.crypto.Cipher
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the "PIN and fingerprint" screen just did, shown once on the overview. */
enum class SecurityNotice { PinChanged, BiometricsOn, BiometricsOff, Failed }

/** Why the current PIN is being asked for. */
enum class PinPurpose { ChangePin, EnableBiometrics }

sealed interface SecurityStep {
    /**
     * [biometricsAvailable]: the phone has a strong fingerprint or face sensor with something enrolled.
     * [decoyEntry]: show the "Decoy wallet" entry (only in the real wallet). [decoyExists]: a decoy is set up,
     * which keeps fingerprint unlock off.
     */
    data class Overview(
        val biometricsOn: Boolean,
        val biometricsAvailable: Boolean,
        val notice: SecurityNotice? = null,
        val decoyEntry: Boolean = false,
        val decoyExists: Boolean = false,
        val canChangePin: Boolean = true,
    ) : SecurityStep

    /** The current PIN, first: nothing here changes without it. */
    data class CurrentPin(
        val purpose: PinPurpose,
        val entered: Int = 0,
        val wrongTriesLeft: Int? = null,
        val lockedOut: Boolean = false,
    ) : SecurityStep

    /**
     * [weak]: the last try was too easy to guess; [mismatch]: the confirmation didn't match; [taken]: the PIN is not
     * allowed for a reason the screen doesn't explain (it already opens the other wallet); [paused]: after too many
     * wrong tries nothing can be checked for a while.
     */
    data class NewPin(
        val entered: Int = 0,
        val weak: Boolean = false,
        val mismatch: Boolean = false,
        val taken: Boolean = false,
        val paused: Boolean = false,
    ) : SecurityStep

    data class ConfirmNewPin(val entered: Int = 0) : SecurityStep

    /** The system's biometric sheet is up, turning biometrics on. */
    data object EnrollBiometrics : SecurityStep

    data object Working : SecurityStep
}

/**
 * Settings → "PIN and fingerprint": change the PIN, turn biometric unlock on or off.
 *
 * PINs live only in [PinBuffer]s and short-lived char arrays, wiped as soon as they are used or the person backs out.
 */
@HiltViewModel
class SecurityViewModel internal constructor(
    private val vault: SeedVault,
    private val decoy: DecoyWallet,
    private val active: ActiveProfile,
    sensorAvailable: Boolean,
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(vault: SeedVault, decoy: DecoyWallet, active: ActiveProfile, @ApplicationContext context: Context) :
        this(vault, decoy, active, canUseStrongBiometrics(context), Dispatchers.IO)

    /** Inside the decoy wallet fingerprint unlock can't be turned on, so it is offered as unavailable. */
    private val biometricsAvailable = sensorAvailable && !active.isDecoy

    private val _step = MutableStateFlow<SecurityStep>(overview())
    val step: StateFlow<SecurityStep> = _step.asStateFlow()

    private val pin = PinBuffer(PinRules.LENGTH)

    /** The checked current PIN, kept until the change or the biometric enrolment is done. */
    private var currentPin: CharArray? = null

    /** The new PIN between "new" and "confirm". */
    private var newPin: CharArray? = null

    private var checking = false

    private fun overview(notice: SecurityNotice? = null) =
        SecurityStep.Overview(
            biometricsOn = vault.isBiometricsEnabled(),
            biometricsAvailable = biometricsAvailable,
            notice = notice,
            decoyEntry = !active.isDecoy,
            decoyExists = decoy.hasDecoy(),
            canChangePin = vault.canChangePin(),
        )

    /** Reads the overview again, after the decoy screen may have changed something. */
    fun refresh() {
        if (_step.value is SecurityStep.Overview) _step.value = overview()
    }

    fun onChangePin() {
        if ((_step.value as? SecurityStep.Overview)?.canChangePin == true) ask(PinPurpose.ChangePin)
    }

    /** The biometrics switch. Turning it on needs the PIN; turning it off doesn't (the PIN keeps working). */
    fun onBiometricsSwitch(on: Boolean) {
        if (_step.value !is SecurityStep.Overview) return
        if (on) {
            if (biometricsAvailable && !vault.isBiometricsEnabled()) ask(PinPurpose.EnableBiometrics)
        } else {
            val done = try {
                vault.disableBiometrics()
                true
            } catch (_: Exception) {
                false
            }
            _step.value = overview(if (done) SecurityNotice.BiometricsOff else SecurityNotice.Failed)
        }
    }

    private fun ask(purpose: PinPurpose) {
        if (_step.value !is SecurityStep.Overview) return
        pin.clear()
        _step.value = SecurityStep.CurrentPin(purpose)
    }

    fun onDigit(digit: Char) {
        if (checking) return
        when (val current = _step.value) {
            is SecurityStep.CurrentPin -> {
                if (current.lockedOut) return
                pin.append(digit)
                _step.value = current.copy(entered = pin.size)
                if (pin.isFull) checkCurrent(current.purpose)
            }
            is SecurityStep.NewPin -> {
                pin.append(digit)
                _step.value = SecurityStep.NewPin(entered = pin.size)
                if (!pin.isFull) return
                val typed = pin.copy()
                pin.clear()
                if (PinRules.isWeak(typed)) {
                    typed.fill('0')
                    _step.value = SecurityStep.NewPin(weak = true)
                } else {
                    checkNotTaken(typed)
                }
            }
            is SecurityStep.ConfirmNewPin -> {
                pin.append(digit)
                _step.value = SecurityStep.ConfirmNewPin(entered = pin.size)
                if (pin.isFull) confirmNew()
            }
            else -> Unit
        }
    }

    fun onBackspace() {
        if (checking) return
        pin.backspace()
        _step.value = when (val current = _step.value) {
            is SecurityStep.CurrentPin -> current.copy(entered = pin.size)
            is SecurityStep.NewPin -> current.copy(entered = pin.size)
            is SecurityStep.ConfirmNewPin -> current.copy(entered = pin.size)
            else -> current
        }
    }

    private fun checkCurrent(purpose: PinPurpose) {
        val typed = pin.copy()
        pin.clear()
        checking = true
        viewModelScope.launch {
            val result = try {
                withContext(io) { vault.verifyPin(typed) }
            } catch (e: CancellationException) {
                typed.fill('0')
                throw e
            } catch (_: Exception) {
                null
            } finally {
                checking = false
            }
            when (result) {
                is PinCheck.Ok -> {
                    currentPin = typed
                    _step.value = when (purpose) {
                        PinPurpose.ChangePin -> SecurityStep.NewPin()
                        PinPurpose.EnableBiometrics -> SecurityStep.EnrollBiometrics
                    }
                }
                is PinCheck.Wrong -> {
                    typed.fill('0')
                    _step.value = SecurityStep.CurrentPin(purpose, wrongTriesLeft = result.freeAttemptsLeft)
                }
                is PinCheck.LockedOut -> {
                    typed.fill('0')
                    _step.value = SecurityStep.CurrentPin(purpose, lockedOut = true)
                }
                null -> {
                    typed.fill('0')
                    _step.value = overview(SecurityNotice.Failed)
                }
            }
        }
    }

    /** The new PIN must not open the other wallet (the decoy from the real one, or the real one from the decoy). */
    private fun checkNotTaken(typed: CharArray) {
        checking = true
        viewModelScope.launch {
            val check = try {
                withContext(io) { decoy.checkNewPin(typed) }
            } catch (e: CancellationException) {
                typed.fill('0')
                throw e
            } catch (_: Exception) {
                NewPinCheck.Taken
            } finally {
                checking = false
            }
            when {
                _step.value !is SecurityStep.NewPin -> typed.fill('0')
                check == NewPinCheck.Free -> {
                    newPin = typed
                    _step.value = SecurityStep.ConfirmNewPin()
                }
                check is NewPinCheck.Paused -> {
                    typed.fill('0')
                    _step.value = SecurityStep.NewPin(paused = true)
                }
                else -> {
                    typed.fill('0')
                    _step.value = SecurityStep.NewPin(taken = true)
                }
            }
        }
    }

    private fun confirmNew() {
        val again = pin.copy()
        pin.clear()
        val first = newPin
        newPin = null
        if (first == null || !first.contentEquals(again)) {
            first?.fill('0')
            again.fill('0')
            _step.value = SecurityStep.NewPin(mismatch = true)
            return
        }
        again.fill('0')
        val old = currentPin ?: return backToOverview()
        currentPin = null
        _step.value = SecurityStep.Working
        viewModelScope.launch {
            val result = try {
                withContext(io) { vault.changePin(old, first) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                old.fill('0')
                first.fill('0')
            }
            _step.value = overview(if (result is PinCheck.Ok) SecurityNotice.PinChanged else SecurityNotice.Failed)
        }
    }

    /** The cipher for the biometric sheet; null (and back to the overview) if it can't be made. */
    fun enrollCipher(): Cipher? = try {
        vault.biometricCipherForEnroll()
    } catch (_: Exception) {
        backToOverview(SecurityNotice.Failed)
        null
    }

    fun onBiometricsConfirmed(cipher: Cipher) {
        val old = currentPin ?: return backToOverview()
        currentPin = null
        _step.value = SecurityStep.Working
        viewModelScope.launch {
            val result = try {
                withContext(io) { vault.enableBiometrics(cipher, old) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                old.fill('0')
            }
            _step.value = overview(if (result is PinCheck.Ok) SecurityNotice.BiometricsOn else SecurityNotice.Failed)
        }
    }

    /** The biometric sheet was closed without a match. */
    fun onBiometricsCancelled() = backToOverview()

    /** System back. False when the screen should close. */
    fun onBack(): Boolean {
        if (_step.value is SecurityStep.Overview) return false
        if (_step.value is SecurityStep.Working) return true
        backToOverview()
        return true
    }

    private fun backToOverview(notice: SecurityNotice? = null) {
        pin.clear()
        currentPin?.fill('0')
        currentPin = null
        newPin?.fill('0')
        newPin = null
        _step.value = overview(notice)
    }

    override fun onCleared() {
        pin.clear()
        currentPin?.fill('0')
        newPin?.fill('0')
    }
}
