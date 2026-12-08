package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.WalletProfile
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
class RecoveryPhraseViewModelTest {

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(active: ActiveProfile = ActiveProfile()): RecoveryPhraseViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return RecoveryPhraseViewModel(FakeVault(), active, dispatcher)
    }

    private fun RecoveryPhraseViewModel.type(digits: String) = digits.forEach(approval::onDigit)

    @Test
    fun theWordsShowOnlyAfterTheRightPin() = runTest {
        val vm = viewModel()
        assertEquals(PhraseStep.Warning, vm.step.value)
        vm.approval.startPin()
        vm.type("000001")
        advanceUntilIdle()
        assertEquals(PhraseStep.Warning, vm.step.value)
        assertTrue(vm.approval.state.value is SigningApproval.State.Pin)
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(12, (vm.step.value as PhraseStep.Words).words.size)
    }

    @Test
    fun leavingTheAppHidesTheWords() = runTest {
        val vm = viewModel()
        vm.approval.startPin()
        vm.type("482915")
        advanceUntilIdle()
        vm.hide()
        assertEquals(PhraseStep.Warning, vm.step.value)
    }

    @Test
    fun backLeavesThePinPadFirst() = runTest {
        val vm = viewModel()
        vm.approval.startPin()
        assertTrue(vm.onBack())
        assertFalse(vm.onBack())
    }

    @Test
    fun theDecoyNeverShowsWords() = runTest {
        val vm = viewModel(active = ActiveProfile().apply { set(WalletProfile.DECOY) })
        vm.approval.startPin()
        vm.type("482915")
        advanceUntilIdle()
        assertEquals(PhraseStep.Warning, vm.step.value)
    }

    @Test
    fun theWordsAreNotPrinted() {
        assertEquals("Words(words=2)", PhraseStep.Words(listOf("abandon", "about")).toString())
    }
}
