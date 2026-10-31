package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.SeedPhrase
import javax.crypto.Cipher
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

    val biometricsEnabled: Boolean get() = vault.isBiometricsEnabled()

    /** Cipher for the biometric sheet; null (and the PIN pad opens) when biometrics are off or were reset. */
    fun biometricCipher(): Cipher? {
        val cipher = runCatching { vault.biometricCipherForUnlock() }.getOrNull()
        if (cipher == null) startPin()
        return cipher
    }

    fun onBiometricAuthenticated(cipher: Cipher) {
        scope.launch {
            val phrase = withContext(Dispatchers.IO) { runCatching { vault.readPhraseWithBiometrics(cipher) }.getOrNull() }
            if (phrase == null) startPin() else approved(phrase)
        }
    }

    fun startPin() {
        pin.clear()
        _state.value = State.Pin(entered = 0)
    }

    /** Leaves PIN entry without signing. */
    fun cancel() {
        pin.clear()
        _state.value = State.Idle
    }

    fun onDigit(digit: Char) {
        val current = _state.value as? State.Pin ?: return
        if (current.message is PinCheck.LockedOut) return
        pin.append(digit)
        _state.value = current.copy(entered = pin.size, message = if (pin.size == 1) null else current.message)
        if (!pin.isFull) return
        val typed = pin.copy()
        pin.clear()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    vault.readPhrase(typed)
                } finally {
                    typed.fill('0')
                }
            }
            when (result) {
                is PinCheck.Ok -> approved(result.value)
                is PinCheck.Wrong -> _state.value = State.Pin(entered = 0, message = result)
                is PinCheck.LockedOut -> {
                    _state.value = State.Pin(entered = 0, message = result)
                    delay(result.retryInMillis)
                    _state.update { if (it is State.Pin) it.copy(message = null) else it }
                }
            }
        }
    }

    fun onBackspace() {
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
