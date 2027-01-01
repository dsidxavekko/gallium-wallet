package app.gallium.wallet.feature.onboarding

import androidx.test.core.app.ApplicationProvider
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.CloudBackup
import app.gallium.wallet.core.data.CloudBackupStore
import app.gallium.wallet.core.data.OldWallet
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import javax.crypto.Cipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A wallet left by an earlier version: restored from its phrase, and deleted only if the person agrees. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OldWalletTest {

    private val words = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    private val typed = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val other = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")

    private val wallets = object : HdWalletFactory {
        override fun generate(wordCount: Int) = SeedPhrase.parse(words)!!
        override fun isValid(phrase: SeedPhrase) = true
        override fun isValidWord(word: String) = word in words.split(" ")
        override fun suggest(prefix: String, limit: Int): List<String> = emptyList()
        override fun address(phrase: SeedPhrase) = typed
    }

    private class Vault(private val old: OldWallet?) : SeedVault {
        override fun hasWallet() = false
        override fun oldWallet() = old
        var erased = 0
        var eraseFails = false
        override fun eraseOldWallet() {
            check(!eraseFails)
            erased++
        }
        override fun address(): EvmAddress? = null
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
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

    private val noCloud = object : CloudBackupStore {
        override suspend fun put(accessToken: String, file: ByteArray) = error("unused")
        override suspend fun get(accessToken: String): ByteArray? = error("unused")
    }

    private lateinit var vault: Vault

    private fun viewModel(old: OldWallet?) =
        OnboardingViewModel(wallets, Vault(old).also { vault = it }, ApplicationProvider.getApplicationContext(), CloudBackup(noCloud))

    private fun OnboardingViewModel.typePhrase() {
        onImportWallet()
        onPaste(words)
        onImportContinue()
        assertEquals(OnboardingStep.ConfirmImport(typed), step.value)
    }

    @Test
    fun withoutAnOldWalletNothingIsAsked() {
        val vm = viewModel(old = null)
        assertEquals(OnboardingStep.Welcome, vm.step.value)
        vm.onCreateWallet()
        assertFalse(vm.askReplace.value)
        assertEquals(OnboardingStep.Warning, vm.step.value)
    }

    @Test
    fun theOldWalletsOwnPhraseNeedsNoQuestion() {
        val vm = viewModel(OldWallet(typed))
        assertEquals(OnboardingStep.OldWallet(typed), vm.step.value)
        vm.typePhrase()
        vm.onImportConfirmed()
        assertFalse(vm.askReplace.value)
        assertEquals(OnboardingStep.CreatePin(0), vm.step.value)
    }

    @Test
    fun anotherPhraseAsksBeforeTheOldWalletIsReplaced() {
        for (old in listOf(OldWallet(other), OldWallet(null))) {
            val vm = viewModel(old)
            vm.typePhrase()
            vm.onImportConfirmed()
            assertTrue(vm.askReplace.value)
            vm.onReplaceAnswer(agreed = false)
            assertEquals(OnboardingStep.ConfirmImport(typed), vm.step.value)
            assertEquals(0, vault.erased)
            vm.onImportConfirmed()
            vm.onReplaceAnswer(agreed = true)
            assertFalse(vm.askReplace.value)
            // Never on to a PIN: the old wallet's data must be gone before another wallet is made.
            assertEquals(1, vault.erased)
            assertEquals(OnboardingStep.ConfirmImport(typed), vm.step.value)
        }
    }

    @Test
    fun aNewWalletAsksFirstToo() {
        val vm = viewModel(OldWallet(typed))
        vm.onCreateWallet()
        assertTrue(vm.askReplace.value)
        assertEquals(OnboardingStep.OldWallet(typed), vm.step.value)
        vm.onReplaceAnswer(agreed = false)
        assertEquals(0, vault.erased)
        vm.onCreateWallet()
        vm.onReplaceAnswer(agreed = true)
        assertEquals(1, vault.erased)
        assertEquals(OnboardingStep.OldWallet(typed), vm.step.value)
        assertFalse(vm.onBack())
    }

    @Test
    fun anAnswerNobodyAskedForErasesNothing() {
        viewModel(OldWallet(typed)).onReplaceAnswer(agreed = true)
        assertEquals(0, vault.erased)
    }

    @Test
    fun aFailedEraseIsSaid() {
        val vm = viewModel(OldWallet(typed))
        vault.eraseFails = true
        vm.onCreateWallet()
        vm.onReplaceAnswer(agreed = true)
        assertEquals(OnboardingStep.Error, vm.step.value)
    }
}
