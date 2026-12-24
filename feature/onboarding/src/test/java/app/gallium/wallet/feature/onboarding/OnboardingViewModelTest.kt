package app.gallium.wallet.feature.onboarding

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.CloudBackup
import app.gallium.wallet.core.data.CloudBackupStore
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnboardingViewModelTest {

    private val words = "abandon ability able about above absent absorb abstract absurd abuse access accident".split(" ")
    private val phrase = SeedPhrase.parse(words.joinToString(" "))!!
    private val address = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")

    private inner class Wallets : HdWalletFactory {
        override fun generate(wordCount: Int): SeedPhrase = phrase
        override fun isValid(phrase: SeedPhrase) = phrase == this@OnboardingViewModelTest.phrase
        override fun isValidWord(word: String) = word in words
        override fun suggest(prefix: String, limit: Int): List<String> =
            if (prefix.isEmpty()) emptyList() else words.filter { it.startsWith(prefix) }.take(limit)
        override fun address(phrase: SeedPhrase): EvmAddress {
            require(isValid(phrase)) { "Invalid seed phrase" }
            return address
        }
    }

    private class Vault : SeedVault {
        var savedPin: String? = null
        var fails = false

        /** When set, [save] blocks until it opens, the way a slow key derivation does. */
        var gate: CountDownLatch? = null
        val entered = CountDownLatch(1)
        val finished = CountDownLatch(1)

        override fun hasWallet() = false
        override fun address(): EvmAddress? = null
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
            entered.countDown()
            gate?.await(5, TimeUnit.SECONDS)
            if (fails) error("storage is full")
            savedPin = String(pin)
            finished.countDown()
        }
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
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

    private object NoCloud : CloudBackupStore {
        override suspend fun put(accessToken: String, file: ByteArray) = Unit
        override suspend fun get(accessToken: String): ByteArray? = null
    }

    private val vault = Vault()

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): OnboardingViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return OnboardingViewModel(
            Wallets(),
            vault,
            ApplicationProvider.getApplicationContext(),
            CloudBackup(NoCloud, dispatcher, iterations = 1000),
        )
    }

    private fun OnboardingViewModel.type(pin: String) = pin.forEach(::onPinDigit)

    /** The vault is called on a real background thread, so the result is waited for in real time. */
    private fun TestScope.awaitStep(vm: OnboardingViewModel, expected: (OnboardingStep) -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        do {
            advanceUntilIdle()
            if (expected(vm.step.value)) return
            Thread.sleep(10)
        } while (System.currentTimeMillis() < deadline)
        throw AssertionError("Still at ${vm.step.value}")
    }

    private fun toVerify(vm: OnboardingViewModel) {
        vm.onCreateWallet()
        vm.onWarningAccepted()
        vm.onPhraseWrittenDown()
    }

    private fun question(vm: OnboardingViewModel) = (vm.step.value as OnboardingStep.Verify).question

    private fun toCreatePin(vm: OnboardingViewModel) {
        toVerify(vm)
        repeat(3) { vm.onAnswer(question(vm).answer) }
    }

    @Test
    fun aNewWalletIsSavedWithTheChosenPin() = runTest {
        val vm = viewModel()
        toCreatePin(vm)
        vm.type("482915")
        vm.type("482915")
        awaitStep(vm) { it is OnboardingStep.Done || it is OnboardingStep.EnableBiometrics }
        // Offered only where the test device reports a fingerprint sensor.
        if (vm.step.value is OnboardingStep.EnableBiometrics) vm.onSkipBiometrics()
        assertEquals("482915", vault.savedPin)
        assertEquals(OnboardingStep.Done(imported = false), vm.step.value)
    }

    @Test
    fun aWrongAnswerGoesBackToThePhrase() = runTest {
        val vm = viewModel()
        toVerify(vm)
        val question = question(vm)
        vm.onAnswer(question.options.first { it != question.answer })
        assertEquals(OnboardingStep.ShowPhrase(words, retry = true), vm.step.value)
    }

    @Test
    fun aSecondTapOnAnAnswerIsIgnored() = runTest {
        val vm = viewModel()
        toVerify(vm)
        val first = question(vm).answer
        vm.onAnswer(first)
        val second = vm.step.value
        vm.onAnswer(first)
        assertEquals(second, vm.step.value)

        vm.onAnswer(question(vm).answer)
        val last = question(vm).answer
        vm.onAnswer(last)
        vm.onAnswer(last)
        assertEquals(OnboardingStep.CreatePin(0), vm.step.value)
    }

    @Test
    fun anImportedPhraseShowsItsAddress() = runTest {
        val vm = viewModel()
        vm.onImportWallet()
        vm.onPaste(words.joinToString(" "))
        vm.onImportContinue()
        assertEquals(OnboardingStep.ConfirmImport(address), vm.step.value)
    }

    @Test
    fun anUnfinishedLastWordKeepsContinueOff() = runTest {
        val vm = viewModel()
        vm.onImportWallet()
        vm.onPaste(words.dropLast(1).joinToString(" "))
        vm.onKey('a')
        val step = vm.step.value as OnboardingStep.Import
        assertFalse(step.canContinue)
        // Still a possible word: nothing is marked wrong yet.
        assertTrue(step.invalid.isEmpty())
        vm.onImportContinue()
        assertTrue(vm.step.value is OnboardingStep.Import)
    }

    @Test
    fun aMisspelledLastWordIsPointedOut() = runTest {
        val vm = viewModel()
        vm.onImportWallet()
        vm.onPaste(words.dropLast(1).joinToString(" "))
        "abot".forEach(vm::onKey)
        val step = vm.step.value as OnboardingStep.Import
        assertFalse(step.canContinue)
        assertEquals(setOf(11), step.invalid)
        vm.onImportContinue()
        assertTrue(vm.step.value is OnboardingStep.Import)
    }

    @Test
    fun googleIsAskedForOncePerVisit() = runTest {
        val vm = viewModel()
        vm.onRestoreFromDrive()
        vm.onRestoreContinue()
        assertTrue(vm.takeGoogleRequest())
        // The screen rebuilt on the same step asks for nothing.
        assertFalse(vm.takeGoogleRequest())

        vm.onBack()
        vm.onRestoreFromDrive()
        vm.onRestoreContinue()
        assertTrue(vm.takeGoogleRequest())
    }

    @Test
    fun aWeakPinIsRefused() = runTest {
        val vm = viewModel()
        toCreatePin(vm)
        vm.type("111111")
        assertEquals(OnboardingStep.CreatePin(0, PinError.Weak), vm.step.value)
    }

    @Test
    fun differentPinsStartOver() = runTest {
        val vm = viewModel()
        toCreatePin(vm)
        vm.type("482915")
        vm.type("482916")
        assertEquals(OnboardingStep.CreatePin(0, PinError.Mismatch), vm.step.value)
        assertEquals(null, vault.savedPin)
    }

    @Test
    fun aFailedSaveIsShownAndCanBeLeft() = runTest {
        vault.fails = true
        val vm = viewModel()
        toCreatePin(vm)
        vm.type("482915")
        vm.type("482915")
        awaitStep(vm) { it == OnboardingStep.Error }
        vm.onBack()
        assertEquals(OnboardingStep.Welcome, vm.step.value)
    }

    @Test
    fun clearingTheScreenDuringTheSaveDoesNotChangeThePin() = runTest {
        val gate = CountDownLatch(1)
        vault.gate = gate
        val vm = viewModel()
        val store = ViewModelStore()
        ViewModelProvider.create(store, viewModelFactory { initializer { vm } })[OnboardingViewModel::class]
        toCreatePin(vm)
        vm.type("482915")
        vm.type("482915")
        advanceUntilIdle()
        assertTrue(vault.entered.await(5, TimeUnit.SECONDS))

        store.clear()
        gate.countDown()

        assertTrue(vault.finished.await(5, TimeUnit.SECONDS))
        assertEquals("482915", vault.savedPin)
    }
}
