package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.WalletProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(
        vault: FakeVault,
        biometrics: Boolean = true,
        active: ActiveProfile = ActiveProfile(),
        decoy: FakeDecoy = FakeDecoy(vault, active),
        lock: AppLock = AppLock(vault).apply { unlock() },
    ): SecurityViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return SecurityViewModel(vault, decoy, active, biometrics, dispatcher, lock.locked)
    }

    private fun SecurityViewModel.type(digits: String) = digits.forEach(::onDigit)

    @Test
    fun changingThePin() = runTest {
        val vault = FakeVault()
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(SecurityStep.NewPin(), vm.step.value)
        vm.type("730264")
        advanceUntilIdle()
        assertEquals(SecurityStep.ConfirmNewPin(), vm.step.value)
        vm.type("730264")
        advanceUntilIdle()
        assertEquals(listOf("482915" to "730264"), vault.changes)
        assertEquals(SecurityNotice.PinChanged, (vm.step.value as SecurityStep.Overview).notice)
    }

    @Test
    fun aWrongCurrentPinGoesNoFurther() = runTest {
        val vm = viewModel(FakeVault())
        vm.onChangePin()
        vm.type("000001")
        advanceUntilIdle()
        assertEquals(SecurityStep.CurrentPin(PinPurpose.ChangePin, wrongTriesLeft = 4), vm.step.value)
    }

    @Test
    fun aWeakOrMismatchedNewPinIsAskedAgain() = runTest {
        val vault = FakeVault()
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("121212")
        assertEquals(SecurityStep.NewPin(weak = true), vm.step.value)
        vm.type("730264")
        advanceUntilIdle()
        vm.type("730265")
        assertEquals(SecurityStep.NewPin(mismatch = true), vm.step.value)
        advanceUntilIdle()
        assertTrue(vault.changes.isEmpty())
    }

    @Test
    fun turningBiometricsOnNeedsThePin() = runTest {
        val vault = FakeVault()
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(true)
        assertEquals(SecurityStep.CurrentPin(PinPurpose.EnableBiometrics), vm.step.value)
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(SecurityStep.EnrollBiometrics, vm.step.value)
        vm.onBiometricsConfirmed(vault.biometricCipherForEnroll())
        advanceUntilIdle()
        assertEquals("482915", vault.enabledWith)
        assertEquals(SecurityStep.Overview(biometricsOn = true, biometricsAvailable = true, notice = SecurityNotice.BiometricsOn, decoyEntry = true), vm.step.value)
    }

    @Test
    fun cancellingTheBiometricSheetChangesNothing() = runTest {
        val vault = FakeVault()
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(true)
        vm.type("482915")
        advanceUntilIdle()
        vm.onBiometricsCancelled()
        assertFalse(vault.bio)
        assertEquals(SecurityStep.Overview(biometricsOn = false, biometricsAvailable = true, decoyEntry = true), vm.step.value)
    }

    @Test
    fun turningBiometricsOffNeedsNoPin() = runTest {
        val vault = FakeVault(bio = true)
        val vm = viewModel(vault)
        vm.onBiometricsSwitch(false)
        assertFalse(vault.bio)
        assertEquals(SecurityNotice.BiometricsOff, (vm.step.value as SecurityStep.Overview).notice)
    }

    @Test
    fun withoutASensorBiometricsCantBeTurnedOn() = runTest {
        val vm = viewModel(FakeVault(), biometrics = false)
        vm.onBiometricsSwitch(true)
        assertTrue(vm.step.value is SecurityStep.Overview)
    }

    @Test
    fun backFromAnyStepReturnsToTheOverview() = runTest {
        val vm = viewModel(FakeVault())
        vm.onChangePin()
        vm.type("48")
        assertTrue(vm.onBack())
        assertTrue(vm.step.value is SecurityStep.Overview)
        assertFalse(vm.onBack())
    }

    @Test
    fun aNewPinThatOpensTheDecoyIsRefusedWithoutSayingWhy() = runTest {
        val vault = FakeVault()
        val decoy = FakeDecoy(vault).apply { exists = true; decoyPin = "730264" }
        val vm = viewModel(vault, decoy = decoy)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("730264")
        advanceUntilIdle()
        assertEquals(SecurityStep.NewPin(taken = true), vm.step.value)
        assertTrue(vault.changes.isEmpty())
    }

    @Test
    fun insideTheDecoyANewPinEqualToTheRealOneIsRefused() = runTest {
        val real = FakeVault(pin = "482915")
        val active = ActiveProfile().apply { set(WalletProfile.DECOY) }
        val vm = viewModel(real, active = active)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(SecurityStep.NewPin(taken = true), vm.step.value)
    }

    @Test
    fun withADecoyTheOverviewSaysSoAndFingerprintStaysOff() = runTest {
        val vault = FakeVault()
        val decoy = FakeDecoy(vault).apply { exists = true }
        val vm = viewModel(vault, decoy = decoy)
        val overview = vm.step.value as SecurityStep.Overview
        assertTrue(overview.decoyEntry)
        assertTrue(overview.decoyExists)
    }

    @Test
    fun theDecoyEntryIsHiddenWhileTheDecoyIsOpen() = runTest {
        val vault = FakeVault()
        val active = ActiveProfile().apply { set(WalletProfile.DECOY) }
        val decoy = FakeDecoy(vault, active).apply { exists = true }
        val vm = viewModel(vault, active = active, decoy = decoy)
        val overview = vm.step.value as SecurityStep.Overview
        assertFalse(overview.decoyEntry)
        assertFalse(overview.decoyExists)
        // Biometrics can't be turned on from inside the decoy either.
        assertFalse(overview.biometricsAvailable)
        // ... without telling the person to add a fingerprint the phone already has.
        assertTrue(overview.biometricsBlocked)
        vm.onBiometricsSwitch(true)
        assertTrue(vm.step.value is SecurityStep.Overview)
    }

    @Test
    fun aPauseAfterWrongTriesIsNotReportedAsATakenPin() = runTest {
        val vault = FakeVault()
        val decoy = FakeDecoy(vault).apply { exists = true; decoyPin = "730264" }
        val vm = viewModel(vault, decoy = decoy)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        decoy.pausedFor = 30_000
        vm.type("613947")
        advanceUntilIdle()
        assertEquals(SecurityStep.NewPin(paused = true), vm.step.value)
        // Once the pause is over the same free PIN goes through.
        decoy.pausedFor = null
        vm.type("613947")
        advanceUntilIdle()
        assertEquals(SecurityStep.ConfirmNewPin(), vm.step.value)
    }

    @Test
    fun aCheckThatFinishesAfterBackChangesNothing() = runTest {
        val vault = FakeVault()
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("482915")
        vm.onBack()
        advanceUntilIdle()
        assertTrue(vm.step.value is SecurityStep.Overview)
    }

    @Test
    fun lockingTheAppForgetsTheCheckedPin() = runTest {
        val vault = FakeVault()
        val lock = AppLock(vault).apply { unlock() }
        val vm = viewModel(vault, lock = lock)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        lock.lock()
        runCurrent()
        assertTrue(vm.step.value is SecurityStep.Overview)
    }

    @Test
    fun thePadComesBackWhenThePauseIsOver() = runTest {
        val vault = FakeVault().apply { lockedFor = 30_000 }
        val vm = viewModel(vault)
        vm.onChangePin()
        vm.type("000001")
        runCurrent()
        assertTrue((vm.step.value as SecurityStep.CurrentPin).lockedOut)
        advanceTimeBy(30_001)
        assertFalse((vm.step.value as SecurityStep.CurrentPin).lockedOut)
    }
}
