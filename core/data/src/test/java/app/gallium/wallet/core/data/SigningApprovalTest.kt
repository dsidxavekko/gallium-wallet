package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import javax.crypto.Cipher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SigningApprovalTest {

    private val phrase = SeedPhrase.parse("test test test test test test test test test test test junk")!!

    private class FakeVault(val readPhrase: (CharArray) -> PinCheck<SeedPhrase>) : SeedVault {
        val typedPins = mutableListOf<String>()
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> {
            typedPins += String(pin)
            return readPhrase.invoke(pin)
        }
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

    private fun TestScope.approval(vault: SeedVault, approved: MutableList<SeedPhrase>) =
        SigningApproval(vault, this, StandardTestDispatcher(testScheduler)) { approved += it }

    @Test
    fun typingTwelveDigitsQuicklyChecksThePinOnce() = runTest {
        val vault = FakeVault { PinCheck.Ok(phrase) }
        val approved = mutableListOf<SeedPhrase>()
        val approval = approval(vault, approved)

        approval.startPin()
        "482915111111".forEach(approval::onDigit)
        advanceUntilIdle()

        assertEquals(listOf("482915"), vault.typedPins)
        assertEquals(listOf(phrase), approved)
        assertEquals(SigningApproval.State.Idle, approval.state.value)
    }

    @Test
    fun cancellingWhileThePinIsCheckedSignsNothing() = runTest {
        val vault = FakeVault { PinCheck.Ok(phrase) }
        val approved = mutableListOf<SeedPhrase>()
        val approval = approval(vault, approved)

        approval.startPin()
        "482915".forEach(approval::onDigit) // the check starts...
        approval.cancel() // ...and Back is pressed before it ends
        advanceUntilIdle()

        assertEquals(emptyList<SeedPhrase>(), approved)
        assertEquals(SigningApproval.State.Idle, approval.state.value)
    }

    @Test
    fun digitsAreAcceptedAgainAfterAWrongPin() = runTest {
        val vault = FakeVault { PinCheck.Wrong(freeAttemptsLeft = 4) }
        val approval = approval(vault, mutableListOf())

        approval.startPin()
        "000001".forEach(approval::onDigit)
        advanceUntilIdle()
        "000002".forEach(approval::onDigit)
        advanceUntilIdle()

        assertEquals(listOf("000001", "000002"), vault.typedPins)
        assertEquals(SigningApproval.State.Pin(entered = 0, message = PinCheck.Wrong(4)), approval.state.value)
    }

    @Test
    fun vaultFailureLeavesPinEntryInsteadOfCrashing() = runTest {
        val vault = FakeVault { error("Keystore failure") }
        val approved = mutableListOf<SeedPhrase>()
        val approval = approval(vault, approved)

        approval.startPin()
        "482915".forEach(approval::onDigit)
        advanceUntilIdle()

        assertEquals(SigningApproval.State.Idle, approval.state.value)
        assertEquals(emptyList<SeedPhrase>(), approved)
    }
}
