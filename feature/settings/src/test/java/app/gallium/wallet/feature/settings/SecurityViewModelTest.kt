package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SecurityViewModelTest {

    /** A vault whose PIN is [pin]; records what the screen asked of it. */
    private class Vault(var pin: String = "482915", var bio: Boolean = false) : SeedVault {
        val changes = mutableListOf<Pair<String, String>>()
        var enabledWith: String? = null
        override fun verifyPin(pin: CharArray) = if (String(pin) == this.pin) PinCheck.Ok(Unit) else PinCheck.Wrong(freeAttemptsLeft = 4)
        override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> {
            if (String(oldPin) != pin) return PinCheck.Wrong(4)
            changes += String(oldPin) to String(newPin)
            pin = String(newPin)
            return PinCheck.Ok(Unit)
        }
        override fun isBiometricsEnabled() = bio
        override fun disableBiometrics() { bio = false }
        override fun biometricCipherForEnroll(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> {
            enabledWith = String(pin)
            bio = true
            return PinCheck.Ok(Unit)
        }
        override fun hasWallet() = true
        override fun address(): EvmAddress? = null
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
        override fun pinLockoutRemaining() = 0L
        override fun biometricCipherForUnlock(): Cipher? = null
        override fun unlockWithBiometrics(cipher: Cipher) = false
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = null
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(vault: SeedVault, biometrics: Boolean = true): SecurityViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return SecurityViewModel(vault, biometrics, dispatcher)
    }

    private fun SecurityViewModel.type(digits: String) = digits.forEach(::onDigit)

    @Test
    fun changingThePin() = runTest {
        val vault = Vault()
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(SecurityStep.NewPin(), vm.step.value)
        vm.type("730264")
        assertEquals(SecurityStep.ConfirmNewPin(), vm.step.value)
        vm.type("730264")
        advanceUntilIdle()
        assertEquals(listOf("482915" to "730264"), vault.changes)
        assertEquals(SecurityNotice.PinChanged, (vm.step.value as SecurityStep.Overview).notice)
    }

    @Test
    fun aWrongCurrentPinGoesNoFurther() = runTest {
        val vm = viewModel(Vault())
        vm.onChangePin()
        vm.type("000001")
        advanceUntilIdle()
        assertEquals(SecurityStep.CurrentPin(PinPurpose.ChangePin, wrongTriesLeft = 4), vm.step.value)
    }

    @Test
    fun aWeakOrMismatchedNewPinIsAskedAgain() = runTest {
        val vault = Vault()
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("121212")
        assertEquals(SecurityStep.NewPin(weak = true), vm.step.value)
        vm.type("730264")
        vm.type("730265")
        assertEquals(SecurityStep.NewPin(mismatch = true), vm.step.value)
        advanceUntilIdle()
        assertTrue(vault.changes.isEmpty())
    }

    @Test
    fun turningBiometricsOnNeedsThePin() = runTest {
        val vault = Vault()
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(true)
        assertEquals(SecurityStep.CurrentPin(PinPurpose.EnableBiometrics), vm.step.value)
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(SecurityStep.EnrollBiometrics, vm.step.value)
        vm.onBiometricsConfirmed(vault.biometricCipherForEnroll())
        advanceUntilIdle()
        assertEquals("482915", vault.enabledWith)
        assertEquals(SecurityStep.Overview(biometricsOn = true, biometricsAvailable = true, notice = SecurityNotice.BiometricsOn), vm.step.value)
    }

    @Test
    fun cancellingTheBiometricSheetChangesNothing() = runTest {
        val vault = Vault()
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(true)
        vm.type("482915")
        advanceUntilIdle()
        vm.onBiometricsCancelled()
        assertFalse(vault.bio)
        assertEquals(SecurityStep.Overview(biometricsOn = false, biometricsAvailable = true), vm.step.value)
    }

    @Test
    fun turningBiometricsOffNeedsNoPin() = runTest {
        val vault = Vault(bio = true)
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(false)
        assertFalse(vault.bio)
        assertEquals(SecurityNotice.BiometricsOff, (vm.step.value as SecurityStep.Overview).notice)
    }

    @Test
    fun withoutASensorBiometricsCantBeTurnedOn() = runTest {
        val vm = viewModel(Vault(), biometrics = false)
        vm.onBiometricsSwitch(true)
        assertTrue(vm.step.value is SecurityStep.Overview)
    }

    @Test
    fun backFromAnyStepReturnsToTheOverview() = runTest {
        val vm = viewModel(Vault())
        vm.onChangePin()
        vm.type("48")
        assertTrue(vm.onBack())
        assertTrue(vm.step.value is SecurityStep.Overview)
        assertFalse(vm.onBack())
    }
}
