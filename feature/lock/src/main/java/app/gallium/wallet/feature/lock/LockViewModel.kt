package app.gallium.wallet.feature.lock

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.PinBuffer
import app.gallium.wallet.core.data.WalletUnreadableException
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.crypto.Cipher
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LockMessage {
    data class WrongPin(val freeAttemptsLeft: Int) : LockMessage

    /** Too many wrong PINs; [seconds] until the next try. */
    data class Wait(val seconds: Long) : LockMessage

    /** The PIN couldn't be checked this time (a storage or Keystore hiccup); nothing was counted against it. */
    data object CheckFailed : LockMessage

    /**
     * The wallet's storage on this phone can't be opened with any PIN (damaged, or the phone's security key was reset).
     * Not a wrong PIN: the way back is the recovery phrase.
     */
    data object Unreadable : LockMessage
}

data class LockUiState(
    val entered: Int = 0,
    val checking: Boolean = false,
    val message: LockMessage? = null,
    val biometricsEnabled: Boolean = false,
) {
    val canType: Boolean get() = !checking && message !is LockMessage.Wait
}

@HiltViewModel
class LockViewModel internal constructor(
    private val seedVault: SeedVault,
    private val appLock: AppLock,
    /** See [SETTLE_MILLIS]; 0 in tests that run on real time. */
    private val settleMillis: Long,
    private val minimumMillis: Long = 0,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, appLock: AppLock) : this(seedVault, appLock, SETTLE_MILLIS, MINIMUM_PIN_MILLIS)

    private val pin = PinBuffer(PinRules.LENGTH)
    private val _state = MutableStateFlow(LockUiState())
    val state: StateFlow<LockUiState> = _state.asStateFlow()
    private var countdown: Job? = null

    /** Called each time the lock screen appears. */
    fun onShown() {
        pin.clear()
        _state.value = LockUiState(biometricsEnabled = runCatching { seedVault.isBiometricsEnabled() }.getOrDefault(false))
        viewModelScope.launch {
            // A storage error here must not crash the lock screen: the PIN pad is the way in.
            val wait = withContext(Dispatchers.IO) { runCatching { seedVault.pinLockoutRemaining() }.getOrDefault(0L) }
            if (wait > 0) startCountdown(wait)
        }
    }

    fun onDigit(digit: Char) {
        if (!_state.value.canType) return
        pin.append(digit)
        _state.update { it.copy(entered = pin.size, message = if (pin.size == 1) null else it.message) }
        if (pin.isFull) check()
    }

    fun onBackspace() {
        if (!_state.value.canType) return
        pin.backspace()
        _state.update { it.copy(entered = pin.size) }
    }

    /** Cipher for the biometric sheet, or null when biometrics are off (or were reset by a new fingerprint). */
    fun biometricCipher(): Cipher? {
        val cipher = runCatching { seedVault.biometricCipherForUnlock() }.getOrNull()
        if (cipher == null) _state.update { it.copy(biometricsEnabled = false) }
        return cipher
    }

    fun onBiometricAuthenticated(cipher: Cipher) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { seedVault.unlockWithBiometrics(cipher) }.getOrDefault(false) }
            if (ok) unlocked()
        }
    }

    private fun check() {
        val started = SystemClock.elapsedRealtime()
        val typed = pin.copy()
        pin.clear()
        _state.update { it.copy(checking = true) }
        viewModelScope.launch {
            var failure: LockMessage? = null
            val result = withContext(Dispatchers.IO) {
                try {
                    seedVault.unlock(typed)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: WalletUnreadableException) {
                    failure = LockMessage.Unreadable
                    null
                } catch (_: Exception) {
                    // A Keystore or file hiccup: say nothing about the PIN, only that it couldn't be checked.
                    failure = LockMessage.CheckFailed
                    null
                } finally {
                    typed.fill('0')
                }
            }
            // Count storage, profile switching and UI work against one deadline from the last digit.
            // Even on slow devices keep the new wallet under the lock while its UI settles.
            val elapsed = SystemClock.elapsedRealtime() - started
            try {
                if (result is PinCheck.Ok) appLock.setOpening(true)
                delay(pinPresentationDelay(elapsed, minimumMillis, settleMillis))
            } catch (e: CancellationException) {
                appLock.setOpening(false)
                throw e
            }
            when (result) {
                null -> _state.update { it.copy(entered = 0, checking = false, message = failure) }
                is PinCheck.Ok -> unlocked()
                is PinCheck.Wrong -> _state.update {
                    it.copy(entered = 0, checking = false, message = LockMessage.WrongPin(result.freeAttemptsLeft))
                }
                is PinCheck.LockedOut -> {
                    _state.update { it.copy(entered = 0, checking = false) }
                    startCountdown(result.retryInMillis)
                }
            }
        }
    }

    private fun unlocked() {
        countdown?.cancel()
        pin.clear()
        _state.update { LockUiState(biometricsEnabled = it.biometricsEnabled) }
        appLock.unlock()
    }

    private fun startCountdown(millis: Long) {
        countdown?.cancel()
        countdown = viewModelScope.launch {
            // Measured against the monotonic clock, not summed delays: after the phone slept, the count is still right.
            val end = SystemClock.elapsedRealtime() + millis
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                _state.update { it.copy(message = LockMessage.Wait(secondsCeil(left))) }
                delay(left % 1000 + if (left % 1000 == 0L) 1000 else 0)
            }
            _state.update { it.copy(message = null) }
        }
    }

    override fun onCleared() = pin.clear()
}

/**
 * How long the lock screen stays after a PIN was checked, before it shows the result: longer than building the other
 * wallet's UI takes (about 50 ms on an emulator, up to 100 ms at the slow end), so that work is hidden under the lock.
 */
internal const val SETTLE_MILLIS = 150L
private const val MINIMUM_PIN_MILLIS = 1_000L

internal fun pinPresentationDelay(elapsed: Long, minimum: Long, settle: Long): Long =
    maxOf(settle, minimum - elapsed)

internal fun secondsCeil(millis: Long): Long = (millis + 999) / 1000

/** 75 → "1:15". */
internal fun formatWait(seconds: Long): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
