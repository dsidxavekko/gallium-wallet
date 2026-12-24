package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DecoyViewModelTest {

    private val vault = FakeVault(pin = "482915")
    private val active = ActiveProfile()
    private val decoy = FakeDecoy(vault, active)
    private val factory = FakeFactory()

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): DecoyViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return DecoyViewModel(vault, decoy, factory, dispatcher, lock.locked)
    }

    private val lock = AppLock(vault).apply { unlock() }

    /** Puts [vm] in a store, so that clearing the store clears it like a rotation does. */
    private fun storeOf(vm: DecoyViewModel) = ViewModelStore().also { store ->
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
        }
        ViewModelProvider(store, factory)[DecoyViewModel::class.java]
    }

    private fun DecoyViewModel.type(digits: String) = digits.forEach(::onDigit)

    /** Walks the creation flow up to the phrase screen. */
    private fun TestScope.toPhrase(vm: DecoyViewModel, decoyPin: String = "730264") {
        vm.onStart()
        vm.onIntroContinue()
        vm.type("482915")
        advanceUntilIdle()
        vm.type(decoyPin)
        vm.type(decoyPin)
    }

    @Test
    fun withoutADecoyTheOverviewOffersToSetOneUp() = runTest {
        val vm = viewModel()
        assertEquals(DecoyStep.Overview(), vm.step.value)
        vm.onStart()
        assertEquals(DecoyStep.Intro, vm.step.value)
    }

    @Test
    fun creatingTheDecoyShowsANewPhraseOnceAndSavesIt() = runTest {
        val vm = viewModel()
        toPhrase(vm)
        val shown = vm.step.value as DecoyStep.ShowPhrase
        assertEquals(12, shown.words.size)
        assertEquals(1, factory.generated)
        assertFalse(shown.toString().contains("junk"))
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertEquals(DecoyStep.Done(DECOY_ADDRESS), vm.step.value)
        assertTrue(decoy.exists)
        assertEquals("730264", decoy.decoyPin)
        assertEquals(DECOY_ADDRESS, decoy.address)
        assertNotNull(decoy.savedPhrase)
        vm.onDone()
        assertEquals(DecoyStep.Overview(address = DECOY_ADDRESS), vm.step.value)
    }

    @Test
    fun theRealFingerprintIsTurnedOffWhenTheDecoyIsCreated() = runTest {
        vault.bio = true
        val vm = viewModel()
        toPhrase(vm)
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertFalse(vault.bio)
    }

    @Test
    fun aWrongRealPinGoesNoFurther() = runTest {
        val vm = viewModel()
        vm.onStart()
        vm.onIntroContinue()
        vm.type("000001")
        advanceUntilIdle()
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.Create, DecoyPinKind.Real, wrongTriesLeft = 4), vm.step.value)
        assertFalse(decoy.exists)
    }

    @Test
    fun theDecoyPinMustDifferFromTheRealPin() = runTest {
        val vm = viewModel()
        vm.onStart()
        vm.onIntroContinue()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("482915")
        assertEquals(DecoyStep.NewPin(taken = true), vm.step.value)
        assertEquals(0, factory.generated)
    }

    @Test
    fun aWeakOrMismatchedDecoyPinIsAskedAgain() = runTest {
        val vm = viewModel()
        vm.onStart()
        vm.onIntroContinue()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("121212")
        assertEquals(DecoyStep.NewPin(weak = true), vm.step.value)
        vm.type("730264")
        vm.type("730265")
        assertEquals(DecoyStep.NewPin(mismatch = true), vm.step.value)
        assertFalse(decoy.exists)
    }

    @Test
    fun theCreationFlowFailsCleanlyAndForgetsThePhrase() = runTest {
        decoy.failWith = IllegalStateException("boom")
        val vm = viewModel()
        toPhrase(vm)
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertEquals(DecoyStep.Overview(notice = DecoyNotice.Failed), vm.step.value)
        assertNull(decoy.savedPhrase)
        // A second tap on a stale button does nothing: the phrase is gone.
        vm.onPhraseWrittenDown()
        assertEquals(DecoyStep.Overview(notice = DecoyNotice.Failed), vm.step.value)
    }

    @Test
    fun leavingThePhraseScreenDropsThePhrase() = runTest {
        val vm = viewModel()
        toPhrase(vm)
        assertTrue(vm.onBack())
        assertTrue(vm.step.value is DecoyStep.Overview)
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertFalse(decoy.exists)
    }

    private fun existingDecoy() {
        decoy.exists = true
        decoy.decoyPin = "730264"
        decoy.address = DECOY_ADDRESS
    }

    @Test
    fun anExistingDecoyShowsItsAddress() = runTest {
        existingDecoy()
        val vm = viewModel()
        assertEquals(DecoyStep.Overview(address = DECOY_ADDRESS), vm.step.value)
        vm.onStart()
        assertEquals(DecoyStep.Overview(address = DECOY_ADDRESS), vm.step.value)
    }

    @Test
    fun changingTheDecoyPin() = runTest {
        existingDecoy()
        val vm = viewModel()
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.ChangePin, DecoyPinKind.OldDecoy), vm.step.value)
        vm.type("730264")
        vm.type("915376")
        vm.type("915376")
        advanceUntilIdle()
        assertEquals("915376", decoy.decoyPin)
        assertEquals(DecoyStep.Overview(address = DECOY_ADDRESS, notice = DecoyNotice.PinChanged), vm.step.value)
    }

    @Test
    fun aWrongOldDecoyPinAsksForItAgain() = runTest {
        existingDecoy()
        val vm = viewModel()
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("111112")
        vm.type("915376")
        vm.type("915376")
        advanceUntilIdle()
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.ChangePin, DecoyPinKind.OldDecoy, wrongTriesLeft = 3), vm.step.value)
        assertEquals("730264", decoy.decoyPin)
    }

    @Test
    fun theChangedDecoyPinMustDifferFromTheRealPin() = runTest {
        existingDecoy()
        val vm = viewModel()
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("730264")
        vm.type("482915")
        assertEquals(DecoyStep.NewPin(taken = true), vm.step.value)
    }

    @Test
    fun removingNeedsAConfirmationAndThePin() = runTest {
        existingDecoy()
        val vm = viewModel()
        vm.onRemove()
        assertEquals(DecoyStep.Overview(address = DECOY_ADDRESS, confirmRemove = true), vm.step.value)
        vm.onRemoveDismissed()
        assertFalse((vm.step.value as DecoyStep.Overview).confirmRemove)
        vm.onRemove()
        vm.onRemoveConfirmed()
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.Remove, DecoyPinKind.Real), vm.step.value)
        vm.type("000001")
        advanceUntilIdle()
        assertTrue(decoy.exists)
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.Remove, DecoyPinKind.Real, wrongTriesLeft = 4), vm.step.value)
        vm.type("482915")
        advanceUntilIdle()
        assertTrue(decoy.removed)
        assertEquals(DecoyStep.Overview(notice = DecoyNotice.Removed), vm.step.value)
    }

    @Test
    fun inTheDecoyNothingOfTheFeatureShows() = runTest {
        existingDecoy()
        active.set(WalletProfile.DECOY)
        val vm = viewModel()
        assertEquals(DecoyStep.Overview(address = null), vm.step.value)
    }

    @Test
    fun clearingTheScreenWhileTheDecoyIsBeingSavedKeepsTheChosenPins() = runTest {
        val vm = viewModel()
        val store = storeOf(vm)
        toPhrase(vm)
        decoy.whileSaving = { store.clear() }
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertTrue(decoy.exists)
        assertEquals("730264", decoy.decoyPin)
        assertTrue(decoy.givenPins.all { pin -> pin.all { it == '\u0000' } })
    }

    @Test
    fun clearingTheScreenWhileTheDecoyPinIsBeingChangedKeepsTheNewPin() = runTest {
        existingDecoy()
        val vm = viewModel()
        val store = storeOf(vm)
        vm.onChangePin()
        vm.type("482915")
        advanceUntilIdle()
        vm.type("730264")
        decoy.whileSaving = { store.clear() }
        vm.type("915376")
        vm.type("915376")
        advanceUntilIdle()
        assertEquals("915376", decoy.decoyPin)
        assertTrue(decoy.givenPins.all { pin -> pin.all { it == '\u0000' } })
    }

    @Test
    fun aCheckThatFinishesAfterBackDoesNotCarryOutAnEarlierRemoval() = runTest {
        existingDecoy()
        val vm = viewModel()
        vm.onRemove()
        vm.onRemoveConfirmed()
        vm.type("482915")
        vm.onBack()
        vm.onRemove()
        vm.onRemoveConfirmed()
        advanceUntilIdle()
        assertFalse(decoy.removed)
        assertEquals(DecoyStep.CheckPin(DecoyPurpose.Remove, DecoyPinKind.Real), vm.step.value)
    }

    @Test
    fun lockingTheAppDropsThePhraseAndThePins() = runTest {
        val vm = viewModel()
        toPhrase(vm)
        runCurrent()
        lock.lock()
        runCurrent()
        assertTrue(vm.step.value is DecoyStep.Overview)
        vm.onPhraseWrittenDown()
        advanceUntilIdle()
        assertFalse(decoy.exists)
    }

    @Test
    fun thePadComesBackWhenThePauseIsOver() = runTest {
        existingDecoy()
        vault.lockedFor = 30_000
        val vm = viewModel()
        vm.onChangePin()
        vm.type("000001")
        runCurrent()
        assertTrue((vm.step.value as DecoyStep.CheckPin).lockedOut)
        advanceTimeBy(30_001)
        assertFalse((vm.step.value as DecoyStep.CheckPin).lockedOut)
    }
}
