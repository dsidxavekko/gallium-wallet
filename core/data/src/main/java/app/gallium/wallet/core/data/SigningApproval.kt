package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.SeedPhrase
import javax.crypto.Cipher
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unlocks the phrase for one signature with biometrics or the PIN, then hands it to [onApproved].
 * Shared by every screen that signs. The phrase is never stored here.
 */
class SigningApproval(
    private val vault: SeedVault,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onApproved: suspend (SeedPhrase) -> Unit,
) {
    sealed interface State {
        data object Idle : State

        /** PIN entry is showing. [message] is the last wrong-PIN result, if any. */
        data class Pin(val entered: Int, val message: PinCheck<Nothing>? = null) : State
    }

    private val pin = PinBuffer(PinRules.LENGTH)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** True while a PIN or biometric check runs; input is ignored so only one check (and approval) happens. */
    private var checking = false

    /**
     * Bumped by [startPin] and [cancel]. A check that finishes after the person cancelled (or started over) belongs
     * to an old session: it must not approve anything.
     */
    private var session = 0

    val biometricsEnabled: Boolean get() = vault.isBiometricsEnabled()

    /** Cipher for the biometric sheet; null (and the PIN pad opens) when biometrics are off or were reset. */
    fun biometricCipher(): Cipher? {
        val cipher = runCatching { vault.biometricCipherForUnlock() }.getOrNull()
        if (cipher == null) startPin()
        return cipher
    }

    fun onBiometricAuthenticated(cipher: Cipher) {
        if (checking) return
        checking = true
        val started = session
        scope.launch {
            try {
                val phrase = withContext(io) { runCatching { vault.readPhraseWithBiometrics(cipher) }.getOrNull() }
                if (session != started) return@launch
                if (phrase == null) startPin() else approved(phrase)
            } finally {
                checking = false
            }
        }
    }

    fun startPin() {
        session++
        pin.clear()
        _state.value = State.Pin(entered = 0)
    }

    /** Leaves PIN entry without signing, also when the last digit is already being checked. */
    fun cancel() {
        session++
        pin.clear()
        _state.value = State.Idle
    }

    fun onDigit(digit: Char) {
        if (checking) return
        val current = _state.value as? State.Pin ?: return
        if (current.message is PinCheck.LockedOut) return
        pin.append(digit)
        _state.value = current.copy(entered = pin.size, message = if (pin.size == 1) null else current.message)
        if (!pin.isFull) return
        val typed = pin.copy()
        pin.clear()
        checking = true
        val started = session
        scope.launch {
            val lockedOut = try {
                val result = withContext(io) {
                    try {
                        vault.readPhrase(typed)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A Keystore or storage failure: leave PIN entry as if cancelled instead of crashing.
                        null
                    } finally {
                        typed.fill('\u0000')
                    }
                }
                // Cancelled (or started over) while the PIN was being checked: nothing is approved, and the screen
                // stays as the person left it. A wrong PIN still counted in the vault, as it should.
                if (session != started) return@launch
                when (result) {
                    null -> cancel()
                    is PinCheck.Ok -> approved(result.value)
                    is PinCheck.Wrong -> _state.value = State.Pin(entered = 0, message = result)
                    is PinCheck.LockedOut -> _state.value = State.Pin(entered = 0, message = result)
                }
                result as? PinCheck.LockedOut
            } finally {
                checking = false
            }
            if (lockedOut != null) {
                delay(lockedOut.retryInMillis)
                _state.update { if (it is State.Pin) it.copy(message = null) else it }
            }
        }
    }

    fun onBackspace() {
        if (checking) return
        val current = _state.value as? State.Pin ?: return
        pin.backspace()
        _state.value = current.copy(entered = pin.size)
    }

    fun clear() = pin.clear()

    private suspend fun approved(phrase: SeedPhrase) {
        _state.value = State.Idle
        onApproved(phrase)
    }
}
