package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.NewPinCheck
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

internal val DECOY_ADDRESS = EvmAddress("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed")

private const val TEST_PHRASE = "test test test test test test test test test test test junk"

/** A decoy backed by plain fields: it behaves like the real one (nothing is visible from inside the decoy). */
internal class FakeDecoy(private val vault: FakeVault, private val active: ActiveProfile = ActiveProfile()) : DecoyWallet {
    var exists = false
    var decoyPin: String? = null
    var address: EvmAddress? = null
    var savedPhrase: SeedPhrase? = null
    var failWith: Exception? = null
    var removed = false
    /** Runs while the vault is busy, before it reads the PINs it was given. */
    var whileSaving: () -> Unit = {}
    /** The arrays the last call was given, to see that they are wiped afterwards. */
    var givenPins: List<CharArray> = emptyList()

    override fun hasDecoy() = exists && !active.isDecoy
    override fun decoyAddress() = if (hasDecoy()) address else null

    /** Like the real wallet: with no decoy there is nothing to collide with while the real wallet is open. */
    /** Set to answer every check with a pause. */
    var pausedFor: Long? = null

    override fun checkNewPin(pin: CharArray): NewPinCheck {
        pausedFor?.let { return NewPinCheck.Paused(it) }
        val taken = if (active.isDecoy) String(pin) == vault.pin else exists && String(pin) == decoyPin
        return if (taken) NewPinCheck.Taken else NewPinCheck.Free
    }

    override fun createDecoy(phrase: SeedPhrase, address: EvmAddress, realPin: CharArray, decoyPin: CharArray): PinCheck<Unit> {
        failWith?.let { throw it }
        whileSaving()
        givenPins = listOf(realPin, decoyPin)
        val check = vault.verifyPin(realPin)
        if (check is PinCheck.Ok) {
            exists = true
            this.decoyPin = String(decoyPin)
            this.address = address
            savedPhrase = phrase
            vault.bio = false
        }
        return check
    }

    override fun changeDecoyPin(realPin: CharArray, oldDecoyPin: CharArray, newDecoyPin: CharArray): PinCheck<Unit> {
        whileSaving()
        givenPins = listOf(realPin, oldDecoyPin, newDecoyPin)
        val check = vault.verifyPin(realPin)
        if (check !is PinCheck.Ok) return check
        if (String(oldDecoyPin) != decoyPin) return PinCheck.Wrong(freeAttemptsLeft = 3)
        decoyPin = String(newDecoyPin)
        return PinCheck.Ok(Unit)
    }

    override fun removeDecoy(realPin: CharArray): PinCheck<Unit> {
        val check = vault.verifyPin(realPin)
        if (check is PinCheck.Ok) {
            exists = false
            removed = true
            decoyPin = null
        }
        return check
    }
}

/** Always makes the published test phrase. */
internal class FakeFactory : HdWalletFactory {
    var generated = 0
    override fun generate(wordCount: Int): SeedPhrase {
        generated++
        return SeedPhrase.parse(TEST_PHRASE)!!
    }
    override fun isValid(phrase: SeedPhrase) = true
    override fun isValidWord(word: String) = true
    override fun suggest(prefix: String, limit: Int) = emptyList<String>()
    override fun address(phrase: SeedPhrase) = DECOY_ADDRESS
}
