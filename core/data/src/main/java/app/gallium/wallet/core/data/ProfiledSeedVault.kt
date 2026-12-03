package app.gallium.wallet.core.data

import android.content.Context
import android.util.AtomicFile
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's [SeedVault]: two [KeystoreSeedVault]s (the real wallet and the optional decoy) behind one face. Every call
 * goes to the wallet that is open now ([ActiveProfile]); only [unlock] looks at both, and chooses the active wallet.
 * The existence of the decoy is never visible from outside: [hasWallet] and the lock screen see one wallet.
 */
@Singleton
class ProfiledSeedVault @Inject constructor(
    @ApplicationContext context: Context,
    private val active: ActiveProfile,
    private val paths: ProfilePaths,
    walletFactory: HdWalletFactory,
) : SeedVault, DecoyWallet {

    private val now = { KeystoreSeedVault.deviceTime(context) }
    private val tracker = PinAttemptTracker(
        AtomicFile(File(File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).apply { mkdirs() }, "attempts")),
        now,
    )
    private val real = KeystoreSeedVault(context, now, WalletProfile.REAL, tracker, walletFactory::address)
    private val decoy = KeystoreSeedVault(context, now, WalletProfile.DECOY, tracker, walletFactory::address)

    private val open: KeystoreSeedVault get() = if (active.isDecoy) decoy else real

    // --- SeedVault: the open wallet ---

    /** Whether the app has a wallet at all: always the real one, so the decoy cannot change what the app shows. */
    override fun hasWallet(): Boolean = real.hasWallet()

    override fun address(): EvmAddress? = open.address()

    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
        check(!active.isDecoy) { "The decoy wallet is created with createDecoy" }
        real.save(phrase, address, pin)
    }

    override fun verifyPin(pin: CharArray): PinCheck<Unit> = open.verifyPin(pin)

    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = open.readPhrase(pin)

    override fun pinLockoutRemaining(): Long = open.pinLockoutRemaining()

    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = open.changePin(oldPin, newPin)

    // --- Biometrics: only for the real wallet, and only while there is no decoy ---

    override fun isBiometricsEnabled(): Boolean = !active.isDecoy && !decoy.hasWallet() && real.isBiometricsEnabled()

    override fun biometricCipherForEnroll(): Cipher {
        check(!active.isDecoy && !decoy.hasWallet()) { "Biometrics are off while a decoy wallet exists" }
        return real.biometricCipherForEnroll()
    }

    override fun disableBiometrics() = real.disableBiometrics()

    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> {
        check(!active.isDecoy && !decoy.hasWallet()) { "Biometrics are off while a decoy wallet exists" }
        return real.enableBiometrics(cipher, pin)
    }

    override fun biometricCipherForUnlock(): Cipher? = if (isBiometricsEnabled()) real.biometricCipherForUnlock() else null

    override fun unlockWithBiometrics(cipher: Cipher): Boolean {
        if (!isBiometricsEnabled()) return false
        val ok = real.unlockWithBiometrics(cipher)
        if (ok) active.set(WalletProfile.REAL)
        return ok
    }

    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? =
        if (isBiometricsEnabled()) real.readPhraseWithBiometrics(cipher) else null

    // --- Lock screen ---

    /**
     * Tries [pin] on both wallets. When a decoy exists both PINs are always worked through, so a decoy PIN is not
     * slower or faster to be accepted than the real one.
     */
    override fun unlock(pin: CharArray): PinCheck<WalletProfile> {
        val hasDecoy = decoy.hasWallet()
        val result = tracker.attempt(
            open = {
                val realKey = real.openWalletKey(pin)
                // A broken decoy must never keep the real PIN out; without a decoy a dummy derivation of the same
                // cost runs, so a wrong PIN takes equally long whether or not a decoy exists.
                val decoyKey = if (hasDecoy) {
                    try {
                        decoy.openWalletKey(pin)
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    if (PinRules.isWellFormed(pin)) PinKdf.derive(pin, ByteArray(PinKdf.SALT_BYTES)).fill(0)
                    null
                }
                when {
                    realKey != null -> {
                        decoyKey?.fill(0)
                        WalletProfile.REAL to realKey
                    }
                    decoyKey != null -> WalletProfile.DECOY to decoyKey
                    else -> null
                }
            },
            use = { (profile, key) ->
                (if (profile == WalletProfile.DECOY) decoy else real).repairAddress(key)
                key.fill(0)
                profile
            },
        )
        if (result is PinCheck.Ok) active.set(result.value)
        return result
    }

    // --- DecoyWallet ---

    override fun hasDecoy(): Boolean = !active.isDecoy && decoy.hasWallet()

    override fun decoyAddress(): EvmAddress? = if (hasDecoy()) decoy.address() else null

    override fun pinUsedByOtherWallet(pin: CharArray): Boolean {
        if (active.isDecoy) {
            // Inside the decoy this would be an uncounted way to guess the real PIN, so it goes through the shared
            // attempt counter like any PIN entry. A pause counts as "used": the new PIN is not accepted meanwhile.
            return when (val check = tracker.attempt(open = { real.openWalletKey(pin) }, use = { it.fill(0) })) {
                is PinCheck.Ok -> true
                is PinCheck.Wrong -> false
                is PinCheck.LockedOut -> check.retryInMillis >= 0
            }
        }
        if (!decoy.hasWallet()) return false
        // The same goes the other way round: otherwise a phone left unlocked on the real wallet could be used to
        // guess the decoy PIN without limit. A pause counts as "used", as above.
        return when (val check = tracker.attempt(open = { decoy.openWalletKey(pin) }, use = { it.fill(0) })) {
            is PinCheck.Ok -> true
            is PinCheck.Wrong -> false
            is PinCheck.LockedOut -> check.retryInMillis >= 0
        }
    }

    @Synchronized
    override fun createDecoy(phrase: SeedPhrase, address: EvmAddress, realPin: CharArray, decoyPin: CharArray): PinCheck<Unit> {
        check(!active.isDecoy) { "The decoy wallet is set up from the real one" }
        check(!decoy.hasWallet()) { "A decoy wallet already exists" }
        require(!realPin.contentEquals(decoyPin)) { "The decoy PIN must differ from the real PIN" }
        return real.verifyPin(realPin).also { check ->
            if (check is PinCheck.Ok) {
                try {
                    decoy.save(phrase, address, decoyPin)
                } catch (e: Exception) {
                    decoy.erase() // leave neither a half-written decoy nor a changed real wallet
                    throw e
                }
                // A fingerprint can be forced on someone: with a decoy, only PINs unlock the app. Done after the save,
                // so a failed save keeps biometrics; and while the decoy exists they are ignored anyway.
                real.disableBiometrics()
            }
        }
    }

    @Synchronized
    override fun changeDecoyPin(realPin: CharArray, oldDecoyPin: CharArray, newDecoyPin: CharArray): PinCheck<Unit> {
        check(hasDecoy()) { "There is no decoy wallet to change" }
        require(!realPin.contentEquals(newDecoyPin)) { "The decoy PIN must differ from the real PIN" }
        val realCheck = real.verifyPin(realPin)
        if (realCheck !is PinCheck.Ok) return realCheck
        return decoy.changePin(oldDecoyPin, newDecoyPin)
    }

    @Synchronized
    override fun removeDecoy(realPin: CharArray): PinCheck<Unit> {
        check(hasDecoy()) { "There is no decoy wallet to remove" }
        return real.verifyPin(realPin).also { check ->
            if (check is PinCheck.Ok) {
                decoy.erase()
                paths.wipeDecoy()
            }
        }
    }
}
