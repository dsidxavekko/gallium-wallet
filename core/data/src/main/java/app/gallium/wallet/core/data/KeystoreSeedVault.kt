package app.gallium.wallet.core.data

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
import app.gallium.wallet.core.crypto.SeedPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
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
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts the seed phrase with a random wallet key, and keeps that wallet key in two "slots":
 *
 * - **PIN slot** (always): wallet key → AES-GCM with a PBKDF2 key from the PIN → AES-GCM again with a
 *   Keystore key. The Keystore key never leaves the device (StrongBox when available), so PIN guesses
 *   only work here, where [PinAttemptPolicy] slows them down.
 * - **Biometric slot** (optional): wallet key → AES-GCM with a Keystore key that only works right after
 *   a strong biometric check, and is destroyed by the system when a new fingerprint or face is enrolled.
 *
 * The wallet's address is kept next to them, sealed with its own Keystore key: it has to be readable without the PIN
 * (Receive and balances show it), but a changed or damaged file must not pass for the real one. If the file doesn't
 * verify, the vault reports no wallet rather than show an address nobody can vouch for.
 *
 * Files live in noBackupFilesDir, and app backup is disabled.
 */
@Singleton
class KeystoreSeedVault internal constructor(
    context: Context,
    private val now: () -> DeviceTime,
) : SeedVault {

    @Inject constructor(@ApplicationContext context: Context) : this(context, { deviceTime(context) })

    private val keyguard: KeyguardManager? = context.getSystemService(KeyguardManager::class.java)
    private val dir = File(context.noBackupFilesDir, "wallet").apply { mkdirs() }
    private val seedFile = AtomicFile(File(dir, "seed.enc"))
    private val pinFile = AtomicFile(File(dir, "pin.slot"))
    private val bioFile = AtomicFile(File(dir, "bio.slot"))
    private val attemptsFile = AtomicFile(File(dir, "attempts"))
    private val addressFile = AtomicFile(File(dir, "address"))
    private val random = SecureRandom()
    private val addressSealer: Sealer = KeystoreSealer(ADDRESS_KEY_ALIAS)

    /** The address once it has been read and verified (or just saved); the file is only trusted, never re-checked. */
    @Volatile
    private var verifiedAddress: EvmAddress? = null

    override fun hasWallet(): Boolean {
        if (!(seedFile.baseFile.exists() && pinFile.baseFile.exists() && addressFile.baseFile.exists())) return false
        // Only a file that is provably not ours means "no wallet". A Keystore or disk hiccup must not look like one:
        // the person would be offered a fresh start over a wallet that is fine.
        return try {
            readAddress() != null
        } catch (_: Exception) {
            true
        }
    }

    override fun address(): EvmAddress? =
        if (seedFile.baseFile.exists() && pinFile.baseFile.exists() && addressFile.baseFile.exists()) readAddress() else null

    /**
     * The sealed address, or null if the file isn't a valid one: tampered, truncated, left in the old plain-text
     * format, sealed by another key, or not a checksummed address. Other failures (Keystore, disk) are thrown.
     */
    private fun readAddress(): EvmAddress? {
        verifiedAddress?.let { return it }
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
        }
        verifiedAddress = address
        return address
    }

    @Synchronized
    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
        check(!hasWallet()) { "A wallet already exists" }
        require(PinRules.isWellFormed(pin)) { "PIN must be ${PinRules.LENGTH} digits" }
        clearLeftovers()

        val walletKey = ByteArray(WALLET_KEY_BYTES).also(random::nextBytes)
        val plain = phrase.reveal().encodeToByteArray()
        try {
            val seed = gcmEncrypt(walletKey, plain)
            val pinSlot = sealWithPin(walletKey, pin, createKey(PIN_WRAP_KEY_ALIAS, biometricBound = false))
            write(seedFile) { out ->
                out.writeByte(FORMAT_VERSION)
                out.writeBlob(seed)
            }
            write(pinFile) { out -> pinSlot.writeTo(out) }
            // Written last: hasWallet() becomes true only when everything else is in place.
            write(addressFile) { it.write(addressSealer.seal(address.checksummed.encodeToByteArray())) }
            verifiedAddress = address
        } finally {
            plain.fill(0)
            walletKey.fill(0)
        }
    }

    override fun verifyPin(pin: CharArray): PinCheck<Unit> = withPin(pin) { }

    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = withPin(pin, ::decryptSeed)

    @Synchronized
    override fun pinLockoutRemaining(): Long = PinAttemptPolicy.remainingLockout(readAttempts(), now())

    override fun isBiometricsEnabled(): Boolean = bioFile.baseFile.exists()

    /** Only while biometrics are off: making a new key replaces the old one, and a working slot would break. */
    @Synchronized
    override fun biometricCipherForEnroll(): Cipher {
        check(!isBiometricsEnabled()) { "Biometrics are already on" }
        return Cipher.getInstance(TRANSFORMATION).apply {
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
        require(PinRules.isWellFormed(newPin)) { "PIN must be ${PinRules.LENGTH} digits" }
        return withPin(oldPin) { walletKey ->
            val wrapKey = checkNotNull(existingKey(PIN_WRAP_KEY_ALIAS)) { "PIN key is missing" }
            val slot = sealWithPin(walletKey, newPin, wrapKey)
            write(pinFile) { out -> slot.writeTo(out) }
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
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, blob, 0, GCM_IV_BYTES))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            // A new fingerprint or face was added: whoever added it must not get in. PIN still works.
            disableBiometrics()
            null
        }
    }

    @Synchronized
    override fun unlockWithBiometrics(cipher: Cipher): Boolean = withBiometricKey(cipher) { } != null

    @Synchronized
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = withBiometricKey(cipher, ::decryptSeed)

    /** Runs [block] with the wallet key from the biometric slot; null if [cipher] doesn't open it. */
    private fun <T> withBiometricKey(cipher: Cipher, block: (walletKey: ByteArray) -> T): T? {
        if (!isBiometricsEnabled()) return null
        val blob = readBioBlob()
        val walletKey = try {
            cipher.doFinal(blob, GCM_IV_BYTES, blob.size - GCM_IV_BYTES)
        } catch (_: GeneralSecurityException) {
            return null
        }
        try {
            val result = block(walletKey)
            clearAttempts()
            return result
        } finally {
            walletKey.fill(0)
        }
    }

    // --- PIN slot ---

    private class PinSlot(val salt: ByteArray, val iterations: Int, val wrapped: ByteArray) {
        fun writeTo(out: DataOutputStream) {
            out.writeByte(FORMAT_VERSION)
            out.writeBlob(salt)
            out.writeInt(iterations)
            out.writeBlob(wrapped)
        }
    }

    private fun sealWithPin(walletKey: ByteArray, pin: CharArray, wrapKey: SecretKey): PinSlot {
        val salt = ByteArray(PinKdf.SALT_BYTES).also(random::nextBytes)
        val pinKey = PinKdf.derive(pin, salt)
        try {
            val inner = gcmEncrypt(pinKey, walletKey)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, wrapKey)
            return PinSlot(salt, PinKdf.ITERATIONS, cipher.iv + cipher.doFinal(inner))
        } finally {
            pinKey.fill(0)
        }
    }

    /** The wallet key, or null if [pin] is wrong. */
    private fun openWithPin(pin: CharArray): ByteArray? {
        val slot = DataInputStream(pinFile.openRead()).use { input ->
            require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown PIN slot format" }
            PinSlot(salt = input.readBlob(), iterations = input.readInt(), wrapped = input.readBlob())
        }
        val wrapKey = checkNotNull(existingKey(PIN_WRAP_KEY_ALIAS)) { "PIN key is missing" }
        val unwrap = Cipher.getInstance(TRANSFORMATION)
        unwrap.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, slot.wrapped, 0, GCM_IV_BYTES))
        val inner = unwrap.doFinal(slot.wrapped, GCM_IV_BYTES, slot.wrapped.size - GCM_IV_BYTES)

        val pinKey = PinKdf.derive(pin, slot.salt, slot.iterations)
        return try {
            gcmDecrypt(pinKey, inner)
        } catch (_: AEADBadTagException) {
            null
        } finally {
            pinKey.fill(0)
        }
    }

    /** Runs [block] with the wallet key if [pin] is right, applying the wrong-PIN pauses. */
    @Synchronized
    private fun <T> withPin(pin: CharArray, block: (walletKey: ByteArray) -> T): PinCheck<T> {
        val attempts = readAttempts()
        val time = now()
        val wait = PinAttemptPolicy.remainingLockout(attempts, time)
        if (wait > 0) return PinCheck.LockedOut(wait)

        // Count the try as wrong before the slow check: killing the process mid-check must not
        // give a free guess. A right PIN clears it below; a Keystore error leaves it counted.
        val next = PinAttemptPolicy.afterFailure(attempts, time)
        writeAttempts(next)

        val walletKey = if (PinRules.isWellFormed(pin)) openWithPin(pin) else null
        if (walletKey == null) {
            val nextWait = PinAttemptPolicy.remainingLockout(next, time)
            return if (nextWait > 0) {
                PinCheck.LockedOut(nextWait)
            } else {
                PinCheck.Wrong(PinAttemptPolicy.freeAttemptsLeft(next))
            }
        }
        try {
            val result = block(walletKey)
            clearAttempts()
            return PinCheck.Ok(result)
        } finally {
            walletKey.fill(0)
        }
    }

    // --- Seed ---

    private fun decryptSeed(walletKey: ByteArray): SeedPhrase {
        val blob = DataInputStream(seedFile.openRead()).use { input ->
            require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown seed file format" }
            input.readBlob()
        }
        val plain = gcmDecrypt(walletKey, blob)
        try {
            return checkNotNull(SeedPhrase.parse(plain.decodeToString())) { "Stored phrase is corrupted" }
        } finally {
            plain.fill(0)
        }
    }

    // --- Wrong-PIN counter ---
    // Kept outside the Keystore: deleting it needs root, and root access defeats app-level limits anyway.

    private fun readAttempts(): PinAttempts {
        if (!attemptsFile.baseFile.exists()) return PinAttempts()
        return DataInputStream(attemptsFile.openRead()).use { input ->
            require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown attempts format" }
            val failures = input.readInt()
            val last = DeviceTime(input.readLong(), input.readLong(), input.readInt())
            PinAttempts(failures, last)
        }
    }

    private fun writeAttempts(attempts: PinAttempts) {
        val last = checkNotNull(attempts.lastFailure)
        write(attemptsFile) { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeInt(attempts.failures)
            out.writeLong(last.wallMillis)
            out.writeLong(last.elapsedMillis)
            out.writeInt(last.bootCount)
        }
    }

    private fun clearAttempts() = attemptsFile.delete()

    // --- Helpers ---

    private fun readBioBlob(): ByteArray = DataInputStream(bioFile.openRead()).use { input ->
        require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown biometric slot format" }
        input.readBlob()
    }

    /** Removes files and keys left by an unfinished setup or an older format. */
    private fun clearLeftovers() {
        listOf(seedFile, pinFile, bioFile, attemptsFile, addressFile).forEach { it.delete() }
        verifiedAddress = null
        listOf(BIO_KEY_ALIAS, PIN_WRAP_KEY_ALIAS, ADDRESS_KEY_ALIAS, LEGACY_KEY_ALIAS).forEach(::deleteKey)
    }

    private fun gcmEncrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun gcmDecrypt(key: ByteArray, blob: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, blob, 0, GCM_IV_BYTES))
        return cipher.doFinal(blob, GCM_IV_BYTES, blob.size - GCM_IV_BYTES)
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
                // The PIN key works only while the phone is unlocked: with the phone locked, even someone who can
                // run code as the app can't try PINs. Only when the phone has a screen lock, and from Android 13
                // (checked on 16; Keystore on 12 is less predictable here). Wallets made before keep their key.
                if (!biometricBound && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && keyguard?.isDeviceSecure == true) {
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

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val PIN_WRAP_KEY_ALIAS = "gallium_pin_wrap"
        const val BIO_KEY_ALIAS = "gallium_bio_key"
        const val ADDRESS_KEY_ALIAS = "gallium_address"
        /** Key of format 1 (seed encrypted directly, no PIN). Deleted on the next save. */
        const val LEGACY_KEY_ALIAS = "gallium_seed_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val GCM_IV_BYTES = 12
        const val WALLET_KEY_BYTES = 32
        const val FORMAT_VERSION = 2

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
