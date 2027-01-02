package app.gallium.wallet.core.data

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts the seed phrase with a random wallet key, and keeps that wallet key in two "slots":
 *
 * - **PIN slot** (always, [PinSlot]): wallet key → AES-GCM with an Argon2id key from the PIN → AES-GCM again with a
 *   Keystore key. The Keystore key never leaves the device (StrongBox when available), so PIN guesses
 *   only work here, where [PinAttemptPolicy] slows them down.
 * - **Biometric slot** (optional): wallet key → AES-GCM with a Keystore key that only works right after
 *   a strong biometric check, and is destroyed by the system when a new fingerprint or face is enrolled.
 *
 * The wallet's address is kept next to them, sealed with its own Keystore key: it has to be readable without the PIN
 * (Receive and balances show it), but a changed or damaged file must not pass for the real one. If the file doesn't
 * verify, [address] is null rather than an address nobody can vouch for, but the wallet is still there: the seed and
 * the PIN slot are intact. The first time the PIN (or biometrics) opens the wallet, the address is worked out again
 * from the phrase and the file is rewritten, so a damaged file never costs the person their wallet.
 *
 * Files live in noBackupFilesDir, and app backup is disabled. A wallet whose PIN was stored by an earlier version can't
 * be opened ([oldWallet]): its files stay until [save] has stored the same wallet again, or [eraseOldWallet].
 */
@Singleton
class KeystoreSeedVault internal constructor(
    private val context: Context,
    private val now: () -> DeviceTime,
    /** Works out the address of a phrase, to rebuild a damaged address file once the PIN has opened the wallet. */
    private val addressOf: (SeedPhrase) -> EvmAddress,
) : SeedVault {
    @Inject constructor(@ApplicationContext context: Context, walletFactory: HdWalletFactory) :
        this(context, { deviceTime(context) }, walletFactory::address)

    private val keyguard: KeyguardManager? = context.getSystemService(KeyguardManager::class.java)
    private val files = WalletFiles(context)
    private val oldPinStorage = OldPinStorage(context)
    private val seedFile = AtomicFile(files.file("seed.enc"))
    private val pinFile = AtomicFile(files.file("pin.slot"))
    private val bioFile = AtomicFile(files.file("bio.slot"))
    private val addressFile = AtomicFile(files.file("address"))
    private val random = SecureRandom()

    private val attempts = PinAttemptTracker(AtomicFile(files.file("attempts")), now)
    private val addressSealer: Sealer = KeystoreSealer(ADDRESS_KEY_ALIAS)

    /** The address once it has been read and verified (or just saved); the file is only trusted, never re-checked. */
    @Volatile
    private var verifiedAddress: EvmAddress? = null

    /**
     * True when the seed and the PIN slot are there, whatever state they are in: a damaged file must never look like "no
     * wallet", because the person would be offered a fresh start that erases a wallet that may still be opened. (A
     * damaged address is rebuilt from the phrase at the next unlock.)
     */
    override fun hasWallet(): Boolean = seedFile.baseFile.exists() && hasPinSlot()

    override fun address(): EvmAddress? = if (hasWallet()) readAddress() else null

    override fun oldWallet(): OldWallet? {
        if (!seedFile.baseFile.exists() || hasPinSlot()) return null
        // A setup that was cut short has none of these; the address is only written after the PIN slot.
        if (!oldPinStorage.exists() && !pinFile.baseFile.exists() && !addressFile.baseFile.exists()) return null
        return OldWallet(runCatching { readAddress() }.getOrNull())
    }

    /** A PIN slot that is not in the format of Gallium 0.8.x, which this version can't open. */
    private fun hasPinSlot(): Boolean {
        if (!pinFile.baseFile.exists()) return false
        val version = runCatching { pinFile.openRead().use { it.read() } }.getOrNull()
        return version != OLD_PIN_SLOT_VERSION
    }

    /**
     * Called with the wallet key right after the PIN or biometrics opened the wallet: if the address file doesn't
     * verify, the address is derived from the phrase again (it is vouched for by the phrase itself) and saved.
     * Never throws: this must not get in the way of unlocking.
     */
    private fun repairAddress(walletKey: ByteArray) {
        if (verifiedAddress != null) return
        try {
            if (readAddress() != null) return
            val phrase = decryptSeed(walletKey)
            val address = addressOf(phrase)
            write(addressFile) { it.write(addressSealer.seal(address.checksummed.encodeToByteArray())) }
            verifiedAddress = address
        } catch (_: Exception) {
            // Try again next time.
        }
    }

    /**
     * The sealed address, or null if the file isn't a valid one: missing, tampered, truncated, left in the old
     * plain-text format, sealed by another key, or not a checksummed address. Other failures (Keystore, disk) are
     * thrown. Only a good address is remembered: a bad file is read again next time (it may have been repaired).
     */
    private fun readAddress(): EvmAddress? {
        verifiedAddress?.let { return it }
        if (!addressFile.baseFile.exists()) return null
        val address = try {
            EvmAddress(addressSealer.open(addressFile.readFully()).decodeToString())
        } catch (_: BadPaddingException) { // includes AEADBadTagException: the seal doesn't match
            null
        } catch (_: IllegalBlockSizeException) {
            null
        } catch (_: IllegalArgumentException) { // unknown format, or not a checksummed address
            null
        } catch (_: IndexOutOfBoundsException) { // truncated
            null
        } catch (_: java.io.FileNotFoundException) { // deleted meanwhile
            null
        }
        if (address != null) verifiedAddress = address
        return address
    }

    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
        // A copy taken at once: the caller may wipe its array while this is still running.
        val own = pin.copyOf()
        try {
            saveWithPin(phrase, address, own)
        } finally {
            own.fill('\u0000')
        }
    }

    @Synchronized
    private fun saveWithPin(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
        check(!hasWallet()) { "A wallet already exists" }
        require(!PinRules.isWeak(pin)) { "PIN must be ${PinRules.LENGTH} digits that are hard to guess" }
        val old = oldWallet()
        check(old == null || old.address == address) { "Another wallet is still stored here" }

        val walletKey = ByteArray(WALLET_KEY_BYTES).also(random::nextBytes)
        val plain = phrase.reveal().encodeToByteArray()
        try {
            val seed = AesGcm.encrypt(walletKey, plain)
            val slot = PinSlot.seal(walletKey, pin, KeystoreSeal(createKey(PIN_WRAP_KEY_ALIAS, biometricBound = false)), random)
            // It held another wallet key, if there is one at all.
            disableBiometrics()
            // If the app is killed on the way there must be no address rather than another wallet's. (The old wallet's
            // is this one: it stays, so the restore can be finished later.)
            if (old == null) forgetAddress()
            write(seedFile) { out ->
                out.writeByte(FORMAT_VERSION)
                out.writeBlob(seed)
            }
            writePinSlot(slot)
            // The address last: if it is lost on the way, the next unlock rebuilds it from the phrase.
            write(addressFile) { it.write(addressSealer.seal(address.checksummed.encodeToByteArray())) }
            verifiedAddress = address
        } catch (e: Exception) {
            // Not a wallet until everything is stored, so saving can be tried again. An old wallet stays one.
            if (hasPinSlot()) pinFile.delete()
            if (old == null) {
                seedFile.delete()
                forgetAddress()
            }
            throw e
        } finally {
            plain.fill(0)
            walletKey.fill(0)
        }
        // The wallet is stored: what an earlier version left is no longer needed.
        attempts.clear()
        oldPinStorage.delete()
        // Never a reason to call the save failed.
        runCatching { deleteKey(LEGACY_KEY_ALIAS) }
    }

    private fun forgetAddress() {
        addressFile.delete()
        verifiedAddress = null
    }

    override fun eraseOldWallet() {
        checkNotNull(oldWallet()) { "There is no old wallet to erase" }
        // Files, preferences and Keystore keys at once, and the process with what it holds in memory.
        check(context.getSystemService(ActivityManager::class.java).clearApplicationUserData()) { "The app's data could not be cleared" }
    }

    override fun verifyPin(pin: CharArray): PinCheck<Unit> = withPin(pin, ::checkSeed)

    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = withPin(pin, ::decryptSeed)

    override fun pinLockoutRemaining(): Long = attempts.remainingLockout()

    override fun isBiometricsEnabled(): Boolean = bioFile.baseFile.exists()

    /** Only while biometrics are off: making a new key replaces the old one, and a working slot would break. */
    @Synchronized
    override fun biometricCipherForEnroll(): Cipher {
        check(!isBiometricsEnabled()) { "Biometrics are already on" }
        return Cipher.getInstance(AesGcm.TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, createKey(BIO_KEY_ALIAS, biometricBound = true))
        }
    }

    @Synchronized
    override fun disableBiometrics() {
        bioFile.delete()
        deleteKey(BIO_KEY_ALIAS)
    }

    /**
     * Re-seals the wallet key under [newPin]. The Keystore key that wraps the PIN slot is kept, not replaced: the new
     * slot is written in one atomic step, so a failure at any point leaves the old PIN working.
     */
    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> {
        val ownOld = oldPin.copyOf()
        val ownNew = newPin.copyOf()
        try {
            require(!PinRules.isWeak(ownNew)) { "PIN must be ${PinRules.LENGTH} digits that are hard to guess" }
            return withPin(ownOld) { walletKey ->
                val wrapKey = checkNotNull(existingKey(PIN_WRAP_KEY_ALIAS)) { "PIN key is missing" }
                val slot = PinSlot.seal(walletKey, ownNew, KeystoreSeal(wrapKey), random)
                writePinSlot(slot)
            }
        } finally {
            ownOld.fill('\u0000')
            ownNew.fill('\u0000')
        }
    }

    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = withPin(pin) { walletKey ->
        val encrypted = cipher.doFinal(walletKey)
        write(bioFile) { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeBlob(cipher.iv + encrypted)
        }
    }

    @Synchronized
    override fun biometricCipherForUnlock(): Cipher? {
        if (!isBiometricsEnabled()) return null
        val key = existingKey(BIO_KEY_ALIAS)
        if (key == null) {
            disableBiometrics()
            return null
        }
        val blob = readBioBlob()
        return try {
            Cipher.getInstance(AesGcm.TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(AesGcm.TAG_BITS, blob, 0, AesGcm.IV_BYTES))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            // A new fingerprint or face was added: whoever added it must not get in. PIN still works.
            disableBiometrics()
            null
        }
    }

    @Synchronized
    override fun unlockWithBiometrics(cipher: Cipher): Boolean = withBiometricKey(cipher, ::checkSeed) != null

    @Synchronized
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = withBiometricKey(cipher, ::decryptSeed)

    /** Runs [block] with the wallet key from the biometric slot; null if [cipher] doesn't open it. */
    private fun <T> withBiometricKey(cipher: Cipher, block: (walletKey: ByteArray) -> T): T? {
        if (!isBiometricsEnabled()) return null
        val blob = readBioBlob()
        val walletKey = try {
            cipher.doFinal(blob, AesGcm.IV_BYTES, blob.size - AesGcm.IV_BYTES)
        } catch (_: GeneralSecurityException) {
            return null
        }
        try {
            repairAddress(walletKey)
            val result = block(walletKey)
            attempts.clear()
            return result
        } finally {
            walletKey.fill(0)
        }
    }

    // --- PIN slot ---

    /** The layer of the PIN slot that only works on this phone. */
    private class KeystoreSeal(private val key: SecretKey) : PinSlot.OuterSeal {
        // The Keystore makes the IV itself, so this can't be AesGcm, but the layout is the same.
        override fun seal(plain: ByteArray, header: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(AesGcm.TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(header)
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray, header: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(AesGcm.TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(AesGcm.TAG_BITS, sealed, 0, AesGcm.IV_BYTES))
            cipher.updateAAD(header)
            return cipher.doFinal(sealed, AesGcm.IV_BYTES, sealed.size - AesGcm.IV_BYTES)
        }
    }

    /**
     * The wallet key, or null for a wrong PIN. A damaged slot, or a Keystore that lost the key, is a
     * [WalletUnreadableException], never a wrong PIN. Does not count the try: see [withPin].
     */
    private fun openWithPin(pin: CharArray): ByteArray? = try {
        val wrapKey = existingKey(PIN_WRAP_KEY_ALIAS) ?: throw WalletUnreadableException()
        PinSlot.open(pinFile.readFully(), pin, KeystoreSeal(wrapKey))
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw WalletUnreadableException(e)
    } catch (e: java.io.IOException) {
        throw PinNotCheckedException(e)
    } catch (e: GeneralSecurityException) {
        throw PinNotCheckedException(e)
    } catch (e: ProviderException) {
        throw PinNotCheckedException(e)
    } catch (e: OutOfMemoryError) {
        // Argon2id needs 32 MiB at once: without them no PIN was tried.
        throw PinNotCheckedException(java.io.IOException("Not enough memory to check the PIN", e))
    }

    /** Runs [block] with the wallet key if [pin] is right, applying the wrong-PIN pauses. */
    private fun <T> withPin(pin: CharArray, block: (walletKey: ByteArray) -> T): PinCheck<T> =
        attempts.attempt(open = { openWithPin(pin) }, use = { walletKey ->
            try {
                repairAddress(walletKey)
                // A cleanup that was cut short right after a restore.
                if (oldPinStorage.exists()) oldPinStorage.delete()
                block(walletKey)
            } finally {
                walletKey.fill(0)
            }
        })

    // --- Seed ---

    private fun decryptSeed(walletKey: ByteArray): SeedPhrase {
        val plain = openSeed(walletKey)
        try {
            return SeedPhrase.parse(plain.decodeToString()) ?: throw WalletUnreadableException()
        } finally {
            plain.fill(0)
        }
    }

    /** Opens the phrase file and forgets it: a damaged one is told at unlock, not at the first payment. */
    private fun checkSeed(walletKey: ByteArray) = openSeed(walletKey).fill(0)

    /** The phrase as bytes (the caller wipes them). [WalletUnreadableException] when the file is damaged. */
    private fun openSeed(walletKey: ByteArray): ByteArray = try {
        val blob = DataInputStream(seedFile.openRead()).use { input ->
            require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown seed file format" }
            input.readBlob()
        }
        AesGcm.decrypt(walletKey, blob)
    } catch (e: java.io.EOFException) {
        throw WalletUnreadableException(e)
    } catch (e: IllegalArgumentException) {
        throw WalletUnreadableException(e)
    } catch (e: AEADBadTagException) {
        throw WalletUnreadableException(e)
    }

    // --- Helpers ---

    private fun readBioBlob(): ByteArray = DataInputStream(bioFile.openRead()).use { input ->
        require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown biometric slot format" }
        input.readBlob()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(alias: String): SecretKey? = keyStore().getKey(alias, null) as SecretKey?

    private fun deleteKey(alias: String) {
        val keyStore = keyStore()
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun createKey(alias: String, biometricBound: Boolean): SecretKey {
        deleteKey(alias)
        return try {
            generateKey(alias, biometricBound, strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            // A failed first try can leave a half-made entry behind: start clean.
            deleteKey(alias)
            generateKey(alias, biometricBound, strongBox = false)
        } catch (_: ProviderException) {
            // Some devices report a missing or broken StrongBox with a plain ProviderException instead.
            deleteKey(alias)
            generateKey(alias, biometricBound, strongBox = false)
        }
    }

    private fun generateKey(alias: String, biometricBound: Boolean, strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .apply {
                // The PIN key works only while the phone is unlocked (see [keysNeedUnlockedDevice]). Wallets made
                // before keep their key.
                if (!biometricBound && keysNeedUnlockedDevice(Build.VERSION.SDK_INT, keyguard?.isDeviceSecure == true)) {
                    setUnlockedDeviceRequired(true)
                }
                if (biometricBound) {
                    setUserAuthenticationRequired(true)
                    // 0 = every use needs its own biometric check via BiometricPrompt.CryptoObject.
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    setInvalidatedByBiometricEnrollment(true)
                }
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    /** AtomicFile only logs a failed rename: without this a PIN could be reported as changed while the old one stays. */
    private fun writePinSlot(slot: ByteArray) {
        write(pinFile) { out -> out.write(slot) }
        if (!pinFile.readFully().contentEquals(slot)) throw java.io.IOException("The PIN slot was not stored")
    }

    private fun write(file: AtomicFile, block: (DataOutputStream) -> Unit) {
        val stream = file.startWrite()
        try {
            val out = DataOutputStream(stream)
            block(out)
            out.flush()
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    internal companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val PIN_WRAP_KEY_ALIAS = "gallium_pin_wrap"
        const val BIO_KEY_ALIAS = "gallium_bio_key"
        const val ADDRESS_KEY_ALIAS = "gallium_address"
        /** Key of format 1 (seed encrypted directly, no PIN). Deleted on the next save. */
        const val LEGACY_KEY_ALIAS = "gallium_seed_key"
        const val WALLET_KEY_BYTES = 32
        /** Of the seed file and the biometric slot; the PIN slot has its own ([PinSlot.VERSION]). */
        const val FORMAT_VERSION = 2

        /** The first byte of a PIN slot made by Gallium 0.8.x. */
        const val OLD_PIN_SLOT_VERSION = 2

        fun deviceTime(context: Context) = DeviceTime(
            wallMillis = System.currentTimeMillis(),
            elapsedMillis = SystemClock.elapsedRealtime(),
            bootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
        )
    }
}

private fun DataOutputStream.writeBlob(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

private fun DataInputStream.readBlob(): ByteArray {
    val size = readInt()
    require(size in 0..MAX_BLOB_BYTES) { "Corrupted wallet file" }
    return ByteArray(size).also { readFully(it) }
}

private const val MAX_BLOB_BYTES = 4096

/**
 * Whether a PIN key is made to work only while the phone is unlocked, so that with the phone locked even someone who
 * can run code as the app can't try PINs. Only when the phone has a screen lock, and from Android 13 (checked on 16;
 * Keystore on 12 is less predictable here).
 */
internal fun keysNeedUnlockedDevice(sdk: Int, deviceSecure: Boolean): Boolean =
    sdk >= Build.VERSION_CODES.TIRAMISU && deviceSecure
