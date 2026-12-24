package app.gallium.wallet.feature.lock

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.WalletProfile
import app.gallium.wallet.core.data.WalletUnreadableException
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A vault that knows a real PIN, optionally a decoy PIN, and a shared wrong-PIN counter like the real one. */
private class FakeVault(private val realPin: String, private val decoyPin: String? = null) : SeedVault {
    var wrongTries = 0
    var lockoutMillis = 0L
    /** Thrown by every PIN check and by the lockout read, as by a damaged storage. */
    var failure: Exception? = null

    override fun hasWallet() = true
    override fun address(): EvmAddress? = null
    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
    override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("The lock screen must use unlock")
    override fun unlock(pin: CharArray): PinCheck<WalletProfile> {
        failure?.let { throw it }
        if (lockoutMillis > 0) return PinCheck.LockedOut(lockoutMillis)
        val typed = String(pin)
        return when (typed) {
            realPin -> PinCheck.Ok(WalletProfile.REAL)
            decoyPin -> PinCheck.Ok(WalletProfile.DECOY)
            else -> {
                wrongTries++
                if (wrongTries >= 5) lockoutMillis = 30_000
                PinCheck.Wrong(maxOf(0, 5 - wrongTries))
            }
        }
    }
    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
    override fun pinLockoutRemaining() = failure?.let { throw it } ?: lockoutMillis
    override fun isBiometricsEnabled() = false
    override fun biometricCipherForEnroll(): Cipher = error("unused")
    override fun disableBiometrics() = Unit
    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
    override fun biometricCipherForUnlock(): Cipher? = null
    override fun unlockWithBiometrics(cipher: Cipher) = false
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = null
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LockViewModelTest {

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun type(model: LockViewModel, pin: String) = pin.forEach(model::onDigit)

    /** The check runs on the IO dispatcher; wait until it is over. */
    private fun settle(model: LockViewModel) {
        val end = System.currentTimeMillis() + 5_000
        while (model.state.value.checking && System.currentTimeMillis() < end) Thread.sleep(5)
        Thread.sleep(50)
    }

    private fun waitFor(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(5)
    }

    @Test
    fun realPinUnlocksWithTheRealProfile() {
        val vault = FakeVault("482913", decoyPin = "739158")
        val lock = AppLock(vault)
        val model = LockViewModel(vault, lock, settleMillis = 0)
        type(model, "482913")
        waitFor { !lock.locked.value }
        assertFalse(lock.locked.value)
        assertEquals(0, vault.wrongTries)
    }

    @Test
    fun decoyPinUnlocksLikeTheRealOneAndLooksTheSame() {
        val vault = FakeVault("482913", decoyPin = "739158")
        val lock = AppLock(vault)
        val model = LockViewModel(vault, lock, settleMillis = 0)
        type(model, "739158")
        waitFor { !lock.locked.value }
        assertFalse(lock.locked.value)
        assertEquals(LockUiState(), model.state.value)
        assertEquals(0, vault.wrongTries)
    }

    @Test
    fun fasterAndSlowerChecksShareADeadlineAndAlwaysAllowTimeToSettle() {
        for (elapsed in listOf(750L, 770L, 820L, 850L)) {
            assertEquals(1_000L, elapsed + pinPresentationDelay(elapsed, 1_000L, SETTLE_MILLIS))
        }
        assertEquals(SETTLE_MILLIS, pinPresentationDelay(1_200L, 1_000L, SETTLE_MILLIS))
    }

    @Test
    fun everyPinWaitsTheSameBeforeTheResultShows() {
        // Real time: the pause is a delay, which the test dispatcher would never let pass on its own.
        val main = java.util.concurrent.Executors.newSingleThreadExecutor()
        Dispatchers.setMain(main.asCoroutineDispatcher())
        val vault = FakeVault("482913", decoyPin = "739158")
        for (pin in listOf("482913", "739158", "111222")) {
            val lock = AppLock(vault).apply { lock() }
            val model = LockViewModel(vault, lock, settleMillis = 300)
            type(model, pin)
            // Past the PIN check (instant here), still inside the pause: nothing shows yet, whatever the PIN.
            Thread.sleep(100)
            assertTrue(pin, model.state.value.checking)
            assertTrue(pin, lock.locked.value)
            // Only a right PIN lets the wallet's screens be built behind the lock.
            assertEquals(pin, pin != "111222", lock.opening.value)
            waitFor { !model.state.value.checking }
            assertFalse(pin, model.state.value.checking)
            assertFalse(pin, lock.opening.value)
        }
        main.shutdown()
    }

    @Test
    fun unlockReportsTheProfileOfThePinThatWasTyped() {
        val vault = FakeVault("482913", decoyPin = "739158")
        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock("482913".toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault.unlock("739158".toCharArray()))
    }

    @Test
    fun wrongPinCountsOnceAndStaysLocked() {
        val vault = FakeVault("482913", decoyPin = "739158")
        val lock = AppLock(vault)
        val model = LockViewModel(vault, lock, settleMillis = 0)
        type(model, "111222")
        settle(model)
        assertTrue(lock.locked.value)
        assertEquals(1, vault.wrongTries)
        assertEquals(LockMessage.WrongPin(4), model.state.value.message)
    }

    @Test
    fun lockoutIsSharedByBothPins() {
        val vault = FakeVault("482913", decoyPin = "739158")
        val lock = AppLock(vault)
        val model = LockViewModel(vault, lock, settleMillis = 0)
        repeat(5) {
            type(model, "111222")
            settle(model)
        }
        assertEquals(5, vault.wrongTries)
        // Even the right PINs are refused during the pause.
        type(model, "739158")
        settle(model)
        assertTrue(lock.locked.value)
        assertTrue(model.state.value.message is LockMessage.Wait)
    }

    @Test
    fun anUnreadableWalletSaysSoInsteadOfWrongPin() {
        val vault = FakeVault("482913").apply { failure = WalletUnreadableException() }
        val lock = AppLock(vault)
        val model = LockViewModel(vault, lock, settleMillis = 0)
        type(model, "482913")
        settle(model)
        assertTrue(lock.locked.value)
        assertEquals(LockMessage.Unreadable, model.state.value.message)
        assertEquals(0, vault.wrongTries)
    }

    @Test
    fun aStorageHiccupIsShownAsAFailedCheck() {
        val vault = FakeVault("482913").apply { failure = IllegalStateException("keystore") }
        val model = LockViewModel(vault, AppLock(vault), settleMillis = 0)
        type(model, "482913")
        settle(model)
        assertEquals(LockMessage.CheckFailed, model.state.value.message)
        assertTrue(model.state.value.canType)
    }

    @Test
    fun aFailingLockoutReadDoesNotCrashTheLockScreen() {
        val vault = FakeVault("482913").apply { failure = IllegalArgumentException("Unknown attempts format") }
        val model = LockViewModel(vault, AppLock(vault), settleMillis = 0)
        model.onShown()
        Thread.sleep(100)
        assertTrue(model.state.value.canType)
    }
}
