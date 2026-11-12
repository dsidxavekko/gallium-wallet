package app.gallium.wallet.feature.backup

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
class BackupCheckViewModelTest {

    private val phrase = SeedPhrase.parse(
        "abandon ability able about above absent absorb abstract absurd abuse access accident",
    )!!

    private class Vault(private val phrase: SeedPhrase) : SeedVault {
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> =
            if (String(pin) == "482915") PinCheck.Ok(phrase) else PinCheck.Wrong(freeAttemptsLeft = 4)
        override fun hasWallet() = true
        override fun address(): EvmAddress? = null
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
        override fun pinLockoutRemaining() = 0L
        override fun isBiometricsEnabled() = false
        override fun biometricCipherForEnroll(): Cipher = error("unused")
        override fun disableBiometrics() = Unit
        override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
        override fun biometricCipherForUnlock(): Cipher? = null
        override fun unlockWithBiometrics(cipher: Cipher) = false
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = null
    }

    private val marks = mutableListOf<Long>()

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): BackupCheckViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return BackupCheckViewModel(Vault(phrase), { marks += it }, { 1_234L }, dispatcher, { DECOYS })
    }

    private fun TestScope.unlock(viewModel: BackupCheckViewModel, pin: String = "482915") {
        viewModel.approval.startPin()
        pin.forEach(viewModel.approval::onDigit)
        advanceUntilIdle()
    }

    private fun BackupCheckViewModel.question() = (step.value as BackupStep.Question).question

    @Test
    fun rightAnswersPassAndRecordTheCheck() = runTest {
        val vm = viewModel()
        unlock(vm)
        repeat(3) {
            assertTrue(vm.step.value is BackupStep.Question)
            vm.onAnswer(vm.question().answer)
        }
        advanceUntilIdle()
        assertEquals(BackupStep.Passed, vm.step.value)
        assertEquals(listOf(1_234L), marks)
    }

    @Test
    fun theQuestionsComeFromThePhraseAndOfferFourChoices() = runTest {
        val vm = viewModel()
        unlock(vm)
        val first = vm.question()
        assertEquals(4, first.options.size)
        assertEquals(phrase.words[first.position], first.answer)
        assertTrue(first.answer in first.options)
    }

    @Test
    fun aWrongAnswerFailsAndRecordsNothing() = runTest {
        val vm = viewModel()
        unlock(vm)
        vm.onAnswer(vm.question().options.first { it != vm.question().answer })
        advanceUntilIdle()
        assertEquals(BackupStep.Failed, vm.step.value)
        assertTrue(marks.isEmpty())
    }

    @Test
    fun aWrongPinKeepsTheCheckAtTheStart() = runTest {
        val vm = viewModel()
        unlock(vm, pin = "000001")
        assertEquals(BackupStep.Intro, vm.step.value)
    }

    @Test
    fun tryingAgainAsksForTheWalletAgain() = runTest {
        val vm = viewModel()
        unlock(vm)
        vm.onAnswer(vm.question().options.first { it != vm.question().answer })
        vm.onTryAgain()
        assertEquals(BackupStep.Intro, vm.step.value)
    }

    @Test
    fun backLeavesAQuestionButClosesFromTheStart() = runTest {
        val vm = viewModel()
        assertFalse("nothing to go back to: the screen closes", vm.onBack())
        unlock(vm)
        assertTrue(vm.onBack())
        assertEquals(BackupStep.Intro, vm.step.value)
    }

    private companion object {
        val DECOYS = listOf("ocean", "pilot", "frost", "ladder", "bamboo", "nephew", "quantum", "salmon", "turtle", "uncle", "wagon", "zebra")
    }
}
