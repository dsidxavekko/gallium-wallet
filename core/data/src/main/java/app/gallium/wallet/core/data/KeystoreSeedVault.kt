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
 * verify, [address] is null rather than an address nobody can vouch for, but the wallet is still there: the seed and
 * the PIN slot are intact. The first time the PIN (or biometrics) opens the wallet, the address is worked out again
 * from the phrase and the file is rewritten, so a damaged file never costs the person their wallet.
 *
 * Files live in noBackupFilesDir, and app backup is disabled.
 */
class KeystoreSeedVault internal constructor(
    context: Context,
    private val now: () -> DeviceTime,
    private val profile: WalletProfile = WalletProfile.REAL,
    tracker: PinAttemptTracker? = null,
    /** Works out the address of a phrase; lets the vault rebuild a damaged address file once the PIN has opened the wallet. */
    private val addressOf: ((SeedPhrase) -> EvmAddress)? = null,
) : SeedVault {

    private val keyguard: KeyguardManager? = context.getSystemService(KeyguardManager::class.java)
    private val dir = File(
        context.noBackupFilesDir,
        if (profile == WalletProfile.REAL) ProfilePaths.REAL_DIR else ProfilePaths.LEGACY_DECOY_DIR,
    ).apply { mkdirs() }
    private val seedFile = AtomicFile(File(dir, "seed.enc"))
    private val pinFile = AtomicFile(File(dir, "pin.slot"))
    private val bioFile = AtomicFile(File(dir, "bio.slot"))
    private val addressFile = AtomicFile(File(dir, "address"))
    private val random = SecureRandom()

    private val aliasSuffix = if (profile == WalletProfile.REAL) "" else ProfilePaths.LEGACY_DECOY_SUFFIX
    private val pinWrapAlias = PIN_WRAP_KEY_ALIAS + aliasSuffix
    private val bioAlias = BIO_KEY_ALIAS + aliasSuffix
    private val addressAlias = ADDRESS_KEY_ALIAS + aliasSuffix

    /** The wrong-PIN counter lives with the real wallet's files and is shared with the decoy vault. */
    private val attempts: PinAttemptTracker = tracker ?: PinAttemptTracker(
        AtomicFile(File(File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).apply { mkdirs() }, "attempts")),
        now,
    )
    private val addressSealer: Sealer = KeystoreSealer(addressAlias)

    /** The address once it has been read and verified (or just saved); the file is only trusted, never re-checked. */
    @Volatile
    private var verifiedAddress: EvmAddress? = null

    /**
     * True when the seed and the PIN slot are there, whatever the address file says: a damaged or missing address must
     * never look like "no wallet", because the person would be offered a fresh start that erases a wallet that can
     * still be opened. The address is rebuilt from the phrase at the next unlock.
     */
    override fun hasWallet(): Boolean = seedFile.baseFile.exists() && pinFile.baseFile.exists()

    /** Needs only the seed file: with the duress vault there is no pin.slot here. Null until a lost address is rebuilt. */
    override fun address(): EvmAddress? = if (hasSeedFile()) readAddress() else null

    /**
     * Called with the wallet key right after the PIN or biometrics opened the wallet: if the address file doesn't
     * verify, the address is derived from the phrase again (it is vouched for by the phrase itself) and saved.
     * Never throws: this must not get in the way of unlocking.
     */
    internal fun repairAddress(walletKey: ByteArray) {
        val derive = addressOf ?: return
        if (verifiedAddress != null) return
        try {
            if (readAddress() != null) return
            val phrase = decryptSeed(walletKey)
            val address = derive(phrase)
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
        clearLeftovers()

        val walletKey = ByteArray(WALLET_KEY_BYTES).also(random::nextBytes)
        val plain = phrase.reveal().encodeToByteArray()
        try {
            val seed = gcmEncrypt(walletKey, plain)
            val pinSlot = sealWithPin(walletKey, pin, createKey(pinWrapAlias, biometricBound = false))
            write(seedFile) { out ->
                out.writeByte(FORMAT_VERSION)
                out.writeBlob(seed)
            }
            write(pinFile) { out -> pinSlot.writeTo(out) }
            // The address last: if it is lost on the way, the next unlock rebuilds it from the phrase.
            write(addressFile) { it.write(addressSealer.seal(address.checksummed.encodeToByteArray())) }
            verifiedAddress = address
        } finally {
            plain.fill(0)
            walletKey.fill(0)
        }
    }

    // --- Used by ProfiledSeedVault, where the PIN slot lives in the duress vault instead of pin.slot ---

    /**
     * The encrypted phrase is in place (whatever holds the wallet key: pin.slot or the duress vault). The address file
     * doesn't count: it can be rebuilt from the phrase.
     */
    internal fun hasSeedFile(): Boolean = seedFile.baseFile.exists()

    /** A PIN slot of the format before the duress vault (0.8.x): moved into the vault at the first unlock. */
    internal fun hasLegacyPinSlot(): Boolean = pinFile.baseFile.exists()

    /**
     * Encrypts and stores the phrase and the address under a new random wallet key, without a PIN slot, and returns
     * that key: the caller keeps it in the duress vault and wipes it.
     */
    @Synchronized
    internal fun saveWithoutPin(phrase: SeedPhrase, address: EvmAddress): ByteArray {
        clearLeftovers()
        val walletKey = ByteArray(WALLET_KEY_BYTES).also(random::nextBytes)
        val plain = phrase.reveal().encodeToByteArray()
        try {
            val seed = gcmEncrypt(walletKey, plain)
            write(seedFile) { out ->
                out.writeByte(FORMAT_VERSION)
                out.writeBlob(seed)
            }
            write(addressFile) { it.write(addressSealer.seal(address.checksummed.encodeToByteArray())) }
            verifiedAddress = address
            return walletKey
        } catch (e: Exception) {
            walletKey.fill(0)
            throw e
        } finally {
            plain.fill(0)
        }
    }

    /** Deletes the legacy PIN slot and its Keystore key, once the wallet key is safely in the duress vault. */
    @Synchronized
    internal fun dropLegacyPinSlot() {
        pinFile.delete()
        deleteKey(pinWrapAlias)
    }

    /**
     * Deletes a PIN slot that a move into the vault, cut short, left behind. Only once [walletKey] has proved to be the
     * key of the stored phrase: otherwise the old slot could be the only way into it.
     */
    @Synchronized
    internal fun dropLeftoverPinSlot(walletKey: ByteArray) {
        if (!hasLegacyPinSlot()) return
        decryptSeed(walletKey)
        dropLegacyPinSlot()
    }

    /** The phrase, decrypted with a wallet key that came out of the duress vault. */
    internal fun readPhraseWithKey(walletKey: ByteArray): SeedPhrase {
        repairAddress(walletKey)
        return decryptSeed(walletKey)
    }

    /** Stores [walletKey] (from the duress vault) under the biometric key that [cipher] belongs to. */
    @Synchronized
    internal fun enableBiometricsWithKey(cipher: Cipher, walletKey: ByteArray) {
        val encrypted = cipher.doFinal(walletKey)
        write(bioFile) { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeBlob(cipher.iv + encrypted)
        }
    }

    override fun verifyPin(pin: CharArray): PinCheck<Unit> = withPin(pin) { }

    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = withPin(pin, ::decryptSeed)

    override fun pinLockoutRemaining(): Long = attempts.remainingLockout()

    override fun isBiometricsEnabled(): Boolean = bioFile.baseFile.exists()

    /** Only while biometrics are off: making a new key replaces the old one, and a working slot would break. */
    @Synchronized
    override fun biometricCipherForEnroll(): Cipher {
        check(!isBiometricsEnabled()) { "Biometrics are already on" }
        return Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, createKey(bioAlias, biometricBound = true))
        }
    }

    @Synchronized
    override fun disableBiometrics() {
        bioFile.delete()
        deleteKey(bioAlias)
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
                val wrapKey = checkNotNull(existingKey(pinWrapAlias)) { "PIN key is missing" }
                val slot = sealWithPin(walletKey, ownNew, wrapKey)
                write(pinFile) { out -> slot.writeTo(out) }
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
        val key = existingKey(bioAlias)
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
            repairAddress(walletKey)
            val result = block(walletKey)
            attempts.clear()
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

    /** The wallet key, or null if [pin] is wrong. Does not count the try: callers go through the attempt tracker. */
    internal fun openWalletKey(pin: CharArray): ByteArray? {
        if (!PinRules.isWellFormed(pin) || !pinFile.baseFile.exists()) return null
        return openWithPin(pin)
    }

    /**
     * The wallet key, or null for a wrong PIN. Everything checked before the PIN itself (the slot's format, its round
     * count, the Keystore key and its seal) doesn't depend on the PIN: when that fails the slot is damaged, and that is
     * reported as [WalletUnreadableException], never as a wrong PIN.
     */
    private fun openWithPin(pin: CharArray): ByteArray? {
        val slot: PinSlot
        val inner: ByteArray
        try {
            slot = DataInputStream(pinFile.openRead()).use { input ->
                require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown PIN slot format" }
                PinSlot(salt = input.readBlob(), iterations = input.readInt(), wrapped = input.readBlob())
            }
            require(slot.iterations in 1..PinKdf.MAX_ITERATIONS) { "PIN slot asks for an unreasonable number of rounds" }
            val wrapKey = checkNotNull(existingKey(pinWrapAlias)) { "PIN key is missing" }
            val unwrap = Cipher.getInstance(TRANSFORMATION)
            unwrap.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, slot.wrapped, 0, GCM_IV_BYTES))
            inner = unwrap.doFinal(slot.wrapped, GCM_IV_BYTES, slot.wrapped.size - GCM_IV_BYTES)
        } catch (e: java.io.EOFException) {
            throw WalletUnreadableException(e)
        } catch (e: IllegalArgumentException) {
            throw WalletUnreadableException(e)
        } catch (e: IllegalStateException) {
            throw WalletUnreadableException(e)
        } catch (e: AEADBadTagException) {
            throw WalletUnreadableException(e)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletUnreadableException(e)
        } catch (e: java.io.IOException) {
            throw PinNotCheckedException(e)
        } catch (e: GeneralSecurityException) {
            throw PinNotCheckedException(e)
        } catch (e: ProviderException) {
            throw PinNotCheckedException(e)
        }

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
    private fun <T> withPin(pin: CharArray, block: (walletKey: ByteArray) -> T): PinCheck<T> =
        attempts.attempt(open = { openWalletKey(pin) }, use = { walletKey ->
            try {
                repairAddress(walletKey)
                block(walletKey)
            } finally {
                walletKey.fill(0)
            }
        })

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

    // --- Helpers ---

    private fun readBioBlob(): ByteArray = DataInputStream(bioFile.openRead()).use { input ->
        require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown biometric slot format" }
        input.readBlob()
    }

    /** Deletes this wallet's files and keys (removing the decoy wallet). The wrong-PIN counter is shared and stays. */
    @Synchronized
    internal fun erase() = clearLeftovers()

    /** Removes files and keys left by an unfinished setup or an older format. */
    private fun clearLeftovers() {
        listOf(seedFile, pinFile, bioFile, addressFile).forEach { it.delete() }
        verifiedAddress = null
        listOf(bioAlias, pinWrapAlias, addressAlias).plus(if (profile == WalletProfile.REAL) listOf(LEGACY_KEY_ALIAS) else emptyList()).forEach(::deleteKey)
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
