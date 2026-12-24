package app.gallium.wallet.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    private var now = 0L
    private var hasWallet = true
    private fun lock() = AppLock(hasWallet = { hasWallet }, elapsedMillis = { now })

    @Test
    fun coldStartWithWalletIsLocked() {
        assertTrue(lock().locked.value)
    }

    @Test
    fun coldStartWithoutWalletIsUnlocked() {
        hasWallet = false
        assertFalse(lock().locked.value)
    }

    @Test
    fun shortTripToAnotherAppKeepsItUnlocked() {
        val lock = lock().apply { unlock() }
        lock.onBackground()
        now += AppLock.TIMEOUT_MILLIS - 1
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun oneMinuteInBackgroundLocks() {
        val lock = lock().apply { unlock() }
        lock.onBackground()
        now += AppLock.TIMEOUT_MILLIS
        lock.onForeground()
        assertTrue(lock.locked.value)
    }

    @Test
    fun noLockDuringOnboarding() {
        hasWallet = false
        val lock = lock()
        lock.onBackground()
        now += 10 * AppLock.TIMEOUT_MILLIS
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun lockLocksAtOnce() {
        val lock = lock().apply { unlock() }
        lock.lock()
        assertTrue(lock.locked.value)
    }

    @Test
    fun lockDoesNothingWithoutWallet() {
        hasWallet = false
        val lock = lock()
        lock.lock()
        assertFalse(lock.locked.value)
    }

    @Test
    fun foregroundWithoutBackgroundDoesNothing() {
        val lock = lock().apply { unlock() }
        now += 10 * AppLock.TIMEOUT_MILLIS
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun openingEndsWithTheLockEitherWay() {
        val lock = lock().apply { lock(); setOpening(true) }
        assertTrue(lock.locked.value)
        lock.unlock()
        assertFalse(lock.opening.value)

        lock.setOpening(true)
        lock.lock()
        assertFalse(lock.opening.value)
    }
}
