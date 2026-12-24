package app.gallium.wallet.feature.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.CloudBackup
import app.gallium.wallet.core.data.CloudBackupException
import app.gallium.wallet.core.data.CloudBackupStore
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestoreFromDriveTest {

    private val phrase = SeedPhrase.parse(
        "legal winner thank year wave sausage worth useful legal winner thank yellow",
    )!!
    private val address = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val password = "correct horse battery staple"

    private class Wallets(var valid: Boolean = true, private val address: EvmAddress) : HdWalletFactory {
        override fun generate(wordCount: Int): SeedPhrase =
            SeedPhrase.parse("legal winner thank year wave sausage worth useful legal winner thank yellow")!!
        override fun isValid(phrase: SeedPhrase) = valid
        override fun isValidWord(word: String) = true
        override fun suggest(prefix: String, limit: Int): List<String> = emptyList()
        override fun address(phrase: SeedPhrase): EvmAddress = address
    }

    private class Vault : SeedVault {
        override fun hasWallet() = false
        override fun address(): EvmAddress? = null
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = Unit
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

    private class Cloud : CloudBackupStore {
        var file: ByteArray? = null
        var failure: CloudBackupException? = null
        override suspend fun put(accessToken: String, file: ByteArray) {
            this.file = file
        }
        override suspend fun get(accessToken: String): ByteArray? {
            failure?.let { throw it }
            return file
        }
    }

    private val cloud = Cloud()
    private val wallets = Wallets(address = address)

    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun TestScope.viewModel(withBackup: Boolean = true): OnboardingViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val backup = CloudBackup(cloud, dispatcher, iterations = 1000)
        if (withBackup) backup.backUp(phrase, password.toCharArray(), "tok")
        return OnboardingViewModel(wallets, Vault(), ApplicationProvider.getApplicationContext(), backup)
    }

    private fun TestScope.toPassword(vm: OnboardingViewModel) {
        vm.onRestoreFromDrive()
        vm.onRestoreContinue()
        vm.onGoogleToken("tok")
        advanceUntilIdle()
    }

    @Test
    fun theRightPasswordLeadsToTheAddressCheck() = runTest {
        val vm = viewModel()
        toPassword(vm)
        assertEquals(OnboardingStep.RestorePassword(), vm.step.value)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.ConfirmImport(address), vm.step.value)
    }

    @Test
    fun aWrongPasswordLetsTheUserTryAgain() = runTest {
        val vm = viewModel()
        toPassword(vm)
        vm.onRestorePassword("another long password".toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.RestorePassword(wrong = true), vm.step.value)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertTrue(vm.step.value is OnboardingStep.ConfirmImport)
    }

    @Test
    fun noBackupInThisAccount() = runTest {
        val vm = viewModel(withBackup = false)
        toPassword(vm)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.RestoreFailed(RestoreFailure.NoBackup), vm.step.value)
    }

    @Test
    fun aBackupWithAnInvalidPhraseIsDamagedNotAWallet() = runTest {
        val vm = viewModel()
        wallets.valid = false
        toPassword(vm)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.RestoreFailed(RestoreFailure.Damaged), vm.step.value)
    }

    @Test
    fun offlineAndGoogleRefusalAreTold() = runTest {
        val vm = viewModel()
        toPassword(vm)
        cloud.failure = CloudBackupException("offline")
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.RestoreFailed(RestoreFailure.Network), vm.step.value)

        vm.onBack()
        toPassword(vm)
        cloud.failure = CloudBackupException("no", unauthorized = true)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        assertEquals(OnboardingStep.RestoreFailed(RestoreFailure.Google), vm.step.value)
    }

    @Test
    fun googleSaysNo() = runTest {
        val vm = viewModel()
        vm.onRestoreFromDrive()
        vm.onRestoreContinue()
        vm.onGoogleFailed()
        assertEquals(OnboardingStep.RestoreFailed(RestoreFailure.Google), vm.step.value)
    }

    @Test
    fun thePasswordIsWiped() = runTest {
        val vm = viewModel()
        toPassword(vm)
        val typed = password.toCharArray()
        vm.onRestorePassword(typed)
        advanceUntilIdle()
        assertTrue(typed.all { it == '0' })
    }

    @Test
    fun aPasswordWithoutAGoogleTokenDoesNothing() = runTest {
        val vm = viewModel()
        vm.onRestoreFromDrive()
        val typed = password.toCharArray()
        vm.onRestorePassword(typed)
        assertEquals(OnboardingStep.RestoreIntro, vm.step.value)
        assertTrue(typed.all { it == '\u0000' })
    }

    @Test
    fun backFromTheAddressCheckGoesToWelcomeNotToTheWordEntry() = runTest {
        val vm = viewModel()
        toPassword(vm)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        vm.onBack()
        assertEquals(OnboardingStep.Welcome, vm.step.value)
    }

    @Test
    fun backDuringTheRestoreIsIgnored() = runTest {
        val vm = viewModel()
        toPassword(vm)
        vm.onRestorePassword(password.toCharArray())
        vm.onBack()
        assertEquals(OnboardingStep.Restoring, vm.step.value)
    }

    @Test
    fun restoredWalletContinuesWithPinLikeAnImport() = runTest {
        val vm = viewModel()
        toPassword(vm)
        vm.onRestorePassword(password.toCharArray())
        advanceUntilIdle()
        vm.onImportConfirmed()
        assertTrue(vm.step.value is OnboardingStep.CreatePin)
    }

    @Test
    fun aNewPhraseLostWithTheProcessIsReportedNotSilentlyReplaced() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val backup = CloudBackup(cloud, dispatcher, iterations = 1000)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val saved = SavedStateHandle()
        val first = OnboardingViewModel(wallets, Vault(), context, backup, saved)
        assertFalse(first.phraseLost.value)
        first.onCreateWallet()
        first.onWarningAccepted()
        // Only a flag is kept for after the process died, never the words.
        assertEquals(setOf("phrase_shown"), saved.keys())
        assertEquals(true, saved.get<Boolean>("phrase_shown"))

        val restored = SavedStateHandle(mapOf("phrase_shown" to saved.get<Boolean>("phrase_shown")))
        val afterRestart = OnboardingViewModel(wallets, Vault(), context, backup, restored)
        assertEquals(OnboardingStep.Welcome, afterRestart.step.value)
        assertTrue(afterRestart.phraseLost.value)
        afterRestart.onPhraseLostSeen()
        assertFalse(afterRestart.phraseLost.value)
        assertFalse(OnboardingViewModel(wallets, Vault(), context, backup, restored).phraseLost.value)
    }
}
