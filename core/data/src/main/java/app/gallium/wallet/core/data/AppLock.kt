package app.gallium.wallet.core.data

import android.os.SystemClock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the app must show the lock screen. Starts locked when a wallet exists,
 * and locks again after the app has been in the background for [TIMEOUT_MILLIS].
 */
@Singleton
class AppLock internal constructor(
    private val hasWallet: () -> Boolean,
    private val elapsedMillis: () -> Long,
) {
    @Inject constructor(seedVault: SeedVault) : this(seedVault::hasWallet, SystemClock::elapsedRealtime)

    private val _locked = MutableStateFlow(hasWallet())
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var backgroundSince: Long? = null

    fun onBackground() {
        backgroundSince = elapsedMillis()
    }

    fun onForeground() {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (hasWallet() && elapsedMillis() - since >= TIMEOUT_MILLIS) lock()
    }

    /** Locks right now, without waiting for the background timeout (the emergency lock button). */
    fun lock() {
        if (!hasWallet()) return
        _locked.value = true
    }

    /** Called after a correct PIN or biometric check, and when onboarding has just created the wallet. */
    fun unlock() {
        _locked.value = false
    }

    companion object {
        const val TIMEOUT_MILLIS = 60_000L
    }
}
