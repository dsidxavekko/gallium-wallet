package app.gallium.wallet.feature.backup

import app.gallium.wallet.core.crypto.EvmAddress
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudBackupViewModelTest {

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

    private class Cloud : CloudBackupStore {
        var file: ByteArray? = null
        var failure: CloudBackupException? = null
        var lastToken: String? = null
        override suspend fun put(accessToken: String, file: ByteArray) {
            failure?.let { throw it }
            lastToken = accessToken
            this.file = file
        }
        override suspend fun get(accessToken: String): ByteArray? {
            failure?.let { throw it }
            return file
        }
    }

    private val cloud = Cloud()
    private val marks = mutableListOf<Long>()
    private val password = "correct horse battery staple"

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(isDecoy: () -> Boolean = { false }): CloudBackupViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return CloudBackupViewModel(Vault(phrase), CloudBackup(cloud, dispatcher, iterations = 1000), { marks += it }, { 7_000L }, dispatcher, isDecoy)
    }

    private fun TestScope.toPasswordStep(vm: CloudBackupViewModel, pin: String = "482915") {
        vm.onContinue()
        vm.onGoogleToken("tok")
        vm.approval.startPin()
        pin.forEach(vm.approval::onDigit)
        advanceUntilIdle()
    }

    @Test
    fun happyPathSavesAndFinishes() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        assertEquals(CloudStep.Password(), vm.step.value)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        assertEquals(CloudStep.Saved, vm.step.value)
        assertEquals(listOf(7_000L), marks)
        assertEquals("tok", cloud.lastToken)
        assertNotNull(cloud.file)
    }

    @Test
    fun theTokenIsRequestedBeforeThePinAndNeedsConnectingFirst() = runTest {
        val vm = viewModel()
        vm.onGoogleToken("early")
        assertEquals(CloudStep.Intro, vm.step.value)
        vm.onContinue()
        assertEquals(CloudStep.Connecting, vm.step.value)
        vm.onGoogleToken("tok")
        assertEquals(CloudStep.Unlock, vm.step.value)
    }

    @Test
    fun theDecoyWalletCannotStartABackup() = runTest {
        val vm = viewModel(isDecoy = { true })
        vm.onContinue()
        assertEquals(CloudStep.Intro, vm.step.value)
    }

    @Test
    fun googleSaysNo() = runTest {
        val vm = viewModel()
        vm.onContinue()
        vm.onGoogleFailed()
        assertEquals(CloudStep.Failed(CloudFailure.Google), vm.step.value)
    }

    @Test
    fun aShortPasswordIsRefusedAndNothingIsUploaded() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        vm.onSubmit("short".toCharArray(), "short".toCharArray())
        advanceUntilIdle()
        assertEquals(CloudStep.Password(PasswordError.TooShort), vm.step.value)
        assertNull(cloud.file)
    }

    @Test
    fun differentPasswordsAreRefused() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        vm.onSubmit(password.toCharArray(), "another long password".toCharArray())
        advanceUntilIdle()
        assertEquals(CloudStep.Password(PasswordError.Mismatch), vm.step.value)
        assertNull(cloud.file)
    }

    @Test
    fun theTypedPasswordsAreWiped() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        val a = password.toCharArray()
        val b = password.toCharArray()
        vm.onSubmit(a, b)
        advanceUntilIdle()
        assertTrue(a.all { it == '0' })
        assertTrue(b.all { it == '0' })
    }

    @Test
    fun uploadFailureIsShownAndTheScreenCanStartOver() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        cloud.failure = CloudBackupException("offline")
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        assertEquals(CloudStep.Failed(CloudFailure.Upload), vm.step.value)
        assertTrue(marks.isEmpty())
        vm.onTryAgain()
        assertEquals(CloudStep.Intro, vm.step.value)
    }

    @Test
    fun anExpiredTokenAsksForGoogleAgain() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        cloud.failure = CloudBackupException("no", unauthorized = true)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        assertEquals(CloudStep.Failed(CloudFailure.Google), vm.step.value)
    }

    @Test
    fun aWrongPinNeverReachesThePasswordStep() = runTest {
        val vm = viewModel()
        toPasswordStep(vm, pin = "111111")
        assertTrue(vm.step.value is CloudStep.Unlock)
        assertNull(cloud.file)
    }

    @Test
    fun afterTheUploadThePhraseIsGone() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        // A second submit has nothing to save any more.
        cloud.file = null
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        assertNull(cloud.file)
    }

    private fun TestScope.toReplaceStep(vm: CloudBackupViewModel) {
        cloud.file = ByteArray(40)
        toPasswordStep(vm)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
    }

    @Test
    fun anotherBackupAsksBeforeItIsReplaced() = runTest {
        val vm = viewModel()
        toReplaceStep(vm)
        val there = cloud.file
        assertEquals(CloudStep.Replace, vm.step.value)
        assertTrue(cloud.file === there)
        assertTrue(marks.isEmpty())

        vm.onReplace()
        advanceUntilIdle()
        assertEquals(CloudStep.Saved, vm.step.value)
        assertTrue(cloud.file !== there)
        assertEquals(listOf(7_000L), marks)
    }

    @Test
    fun keepingTheOtherBackupChangesNothing() = runTest {
        val vm = viewModel()
        toReplaceStep(vm)
        val there = cloud.file
        assertEquals(true, vm.onBack())
        assertEquals(CloudStep.Intro, vm.step.value)
        vm.onReplace()
        advanceUntilIdle()
        assertTrue(cloud.file === there)
    }

    @Test
    fun leavingTheAppDropsThePhraseThatWasWaiting() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        vm.onStop()
        assertEquals(CloudStep.Intro, vm.step.value)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        advanceUntilIdle()
        assertNull(cloud.file)
    }

    @Test
    fun leavingTheAppDuringTheUploadLetsItFinish() = runTest {
        val vm = viewModel()
        toPasswordStep(vm)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        vm.onStop()
        advanceUntilIdle()
        assertEquals(CloudStep.Saved, vm.step.value)
    }

    @Test
    fun aQuestionThatArrivesInTheBackgroundIsNotKept() = runTest {
        val vm = viewModel()
        cloud.file = ByteArray(40)
        toPasswordStep(vm)
        vm.onSubmit(password.toCharArray(), password.toCharArray())
        vm.onStop()
        advanceUntilIdle()
        assertEquals(CloudStep.Intro, vm.step.value)
    }

    @Test
    fun googleAndTheUnlockAreAskedForOncePerVisit() = runTest {
        val vm = viewModel()
        assertEquals(false, vm.takeGoogleRequest())
        vm.onContinue()
        assertEquals(true, vm.takeGoogleRequest())
        // The screen rebuilt on the same step asks for nothing.
        assertEquals(false, vm.takeGoogleRequest())
        vm.onGoogleToken("tok")
        assertEquals(true, vm.takeUnlockRequest())
        assertEquals(false, vm.takeUnlockRequest())

        vm.onTryAgain()
        vm.onContinue()
        assertEquals(true, vm.takeGoogleRequest())
    }

    @Test
    fun backClosesOnlyFromTheEnds() = runTest {
        val vm = viewModel()
        assertEquals(false, vm.onBack())
        vm.onContinue()
        assertEquals(true, vm.onBack())
        assertEquals(CloudStep.Intro, vm.step.value)
    }
}
