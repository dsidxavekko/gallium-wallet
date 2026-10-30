package app.gallium.wallet.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts the seed phrase with an AES-256-GCM key that never leaves Android Keystore
 * (StrongBox when the device has it). Files live in noBackupFilesDir, and app backup is disabled.
 *
 * TODO(Біометрія і PIN): bind the key to user authentication (setUserAuthenticationRequired)
 *  and read the seed only through BiometricPrompt. Until then the key is device-bound but not auth-bound.
 */
@Singleton
class KeystoreSeedVault @Inject constructor(
    @ApplicationContext context: Context,
) : SeedVault {

    private val dir = File(context.noBackupFilesDir, "wallet").apply { mkdirs() }
    private val seedFile = AtomicFile(File(dir, "seed.enc"))
    private val addressFile = AtomicFile(File(dir, "address"))

    override fun hasWallet(): Boolean = seedFile.baseFile.exists() && addressFile.baseFile.exists()

    override fun address(): EvmAddress? =
        if (addressFile.baseFile.exists()) EvmAddress(addressFile.readFully().decodeToString()) else null

    @Synchronized
    override fun save(phrase: SeedPhrase, address: EvmAddress) {
        check(!hasWallet()) { "A wallet already exists" }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, createKey())
        val plain = phrase.reveal().encodeToByteArray()
        val encrypted = try {
            cipher.doFinal(plain)
        } finally {
            plain.fill(0)
        }

        write(seedFile) { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeInt(cipher.iv.size)
            out.write(cipher.iv)
            out.writeInt(encrypted.size)
            out.write(encrypted)
        }
        write(addressFile) { it.write(address.checksummed.encodeToByteArray()) }
    }

    /** Decrypts the phrase. Internal until the biometric unlock flow exists. */
    internal fun readPhrase(): SeedPhrase {
        val (iv, encrypted) = DataInputStream(seedFile.openRead()).use { input ->
            require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown seed file format" }
            val iv = ByteArray(input.readInt()).also { input.readFully(it) }
            val data = ByteArray(input.readInt()).also { input.readFully(it) }
            iv to data
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, existingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plain = cipher.doFinal(encrypted)
        try {
            return checkNotNull(SeedPhrase.parse(plain.decodeToString())) { "Stored phrase is corrupted" }
        } finally {
            plain.fill(0)
        }
    }

    private fun createKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        // A leftover key from an earlier, unfinished setup is replaced.
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        return try {
            generateKey(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generateKey(strongBox = false)
        }
    }

    private fun generateKey(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    private fun existingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as SecretKey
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
        const val KEY_ALIAS = "gallium_seed_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val FORMAT_VERSION = 1
    }
}
