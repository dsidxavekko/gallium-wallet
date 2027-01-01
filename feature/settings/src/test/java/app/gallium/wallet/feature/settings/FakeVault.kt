package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import javax.crypto.Cipher

/** A vault whose PIN is [pin]; records what the screen asked of it. */
internal class FakeVault(var pin: String = "482915", var bio: Boolean = false) : SeedVault {
    val changes = mutableListOf<Pair<String, String>>()
    var enabledWith: String? = null
    /** Set to answer every PIN with a pause. */
    var lockedFor: Long? = null
    override fun verifyPin(pin: CharArray): PinCheck<Unit> = lockedFor?.let { PinCheck.LockedOut(it) }
        ?: if (String(pin) == this.pin) PinCheck.Ok(Unit) else PinCheck.Wrong(freeAttemptsLeft = 4)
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
    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> =
        if (String(pin) == this.pin) PinCheck.Ok(SeedPhrase.parse(TEST_PHRASE)!!) else PinCheck.Wrong(freeAttemptsLeft = 4)
    override fun pinLockoutRemaining() = 0L
    override fun biometricCipherForUnlock(): Cipher? = null
    override fun unlockWithBiometrics(cipher: Cipher) = false
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = null
}

private const val TEST_PHRASE = "test test test test test test test test test test test junk"
