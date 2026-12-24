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

    private val _opening = MutableStateFlow(false)

    /**
     * True from the moment a PIN proved right until the lock goes away. The wallet's screens may then be built behind
     * the lock, so that opening it takes no longer than refusing a PIN.
     */
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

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
        _opening.value = false
        _locked.value = true
    }

    /** Called after a correct PIN or biometric check, and when onboarding has just created the wallet. */
    fun unlock() {
        _locked.value = false
        _opening.value = false
    }

    /** See [opening]. Whoever sets it takes it back if the lock is not opened after all. */
    fun setOpening(opening: Boolean) {
        _opening.value = opening
    }

    companion object {
        const val TIMEOUT_MILLIS = 60_000L
    }
}
