package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import javax.crypto.Cipher

/** Result of an operation that needs the PIN. */
sealed interface PinCheck<out T> {
    data class Ok<T>(val value: T) : PinCheck<T>

    /** Wrong PIN. [freeAttemptsLeft] is how many more tries are allowed before a pause. */
    data class Wrong(val freeAttemptsLeft: Int) : PinCheck<Nothing>

    /** Too many wrong tries; the next try is allowed after [retryInMillis]. */
    data class LockedOut(val retryInMillis: Long) : PinCheck<Nothing>
}

/**
 * The wallet's storage on this phone can't be opened with any PIN: a file is damaged, or the phone's Keystore
 * lost the key the PIN slot was made with. This is not a wrong PIN and is not counted as one. The money is safe on the
 * network; the way back is the recovery phrase (or a Drive backup) in a fresh install.
 */
class WalletUnreadableException(cause: Throwable? = null) : Exception("The wallet's storage can't be opened", cause)

/** See [SeedVault.oldWallet]. [address] is null when its file can't be read. */
data class OldWallet(val address: EvmAddress?)

/**
 * Stores the single wallet of the app: the encrypted seed phrase and its public address.
 * The phrase can be decrypted with the app PIN, or — if the user turned it on — with biometrics.
 * PIN arrays passed in are wiped by the caller after the call.
 */
interface SeedVault {
    /** True once a wallet has been created or imported. */
    fun hasWallet(): Boolean

    /** Public address of the stored wallet, readable without unlocking. */
    fun address(): EvmAddress?

    /**
     * The wallet an earlier version of the app left on this phone, which this version can't open with any PIN: it has to
     * be restored from its phrase. [hasWallet] is false then. Null when there is none.
     */
    fun oldWallet(): OldWallet? = null

    /**
     * Deletes the [oldWallet] with everything the app has stored and ends the app, like installing it anew. Nothing of a
     * wallet (contacts, notes, history) may be left for the next one: whoever starts it has not shown a PIN or phrase.
     */
    fun eraseOldWallet() = Unit

    /**
     * Encrypts and stores the phrase under [pin]. Fails if a wallet already exists, or if an [oldWallet] does and
     * [address] isn't its address: only its own phrase takes its data over.
     */
    fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray)

    /**
     * Checks the PIN, counting wrong tries. Throws [WalletUnreadableException] when the storage can't be opened with
     * any PIN.
     */
    fun verifyPin(pin: CharArray): PinCheck<Unit>

    /** Decrypts the phrase with the PIN (for signing). Counts wrong tries like [verifyPin]. */
    fun readPhrase(pin: CharArray): PinCheck<SeedPhrase>

    /** Remaining pause after too many wrong PINs; 0 when the user may try now. */
    fun pinLockoutRemaining(): Long

    fun isBiometricsEnabled(): Boolean

    /** A fresh cipher to hand to BiometricPrompt when turning biometrics on. Only while they are off. */
    fun biometricCipherForEnroll(): Cipher

    /** Turns biometric unlock off; the PIN keeps working. */
    fun disableBiometrics()

    /** Replaces the PIN. [oldPin] is checked (and counted) like any PIN entry; the wallet key itself is unchanged. */
    fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit>

    /** Stores the wallet key under the biometric key. [cipher] must be the one BiometricPrompt authenticated. */
    fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit>

    /**
     * A cipher to hand to BiometricPrompt for unlocking, or null if biometrics are off.
     * Returns null (and turns biometrics off) when a new fingerprint or face was enrolled on the device.
     */
    fun biometricCipherForUnlock(): Cipher?

    /** True if [cipher], authenticated by BiometricPrompt, opens the wallet. */
    fun unlockWithBiometrics(cipher: Cipher): Boolean

    /** Decrypts the phrase (for signing) with a [cipher] from [biometricCipherForUnlock] that BiometricPrompt authenticated. */
    fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase?
}
