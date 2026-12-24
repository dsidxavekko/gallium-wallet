package app.gallium.wallet.core.data

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The duress vault's device secret: 32 bytes that never leave this phone, so a copy of the vault file cannot be
 * brute-forced elsewhere. It is an HMAC, by a Keystore key (StrongBox when the phone has one), of a fixed label. The
 * same for every wallet profile, and made on first use whether or not a decoy is ever set up, so it says nothing.
 *
 * If the Keystore loses that key (some phones reset the Keystore when the screen lock changes), a new key would give a
 * different secret, and the vault would refuse every PIN as if it were wrong. So a check value (an HMAC of another
 * label by the same key, which tells nothing about the secret) is kept next to the wallet's files; when it no longer
 * matches, [get] throws [WalletUnreadableException] instead of letting every PIN fail without a word.
 */
internal object DeviceSecret {
    private const val ALIAS = "gallium_device"
    private const val LABEL = "duress/v1/device-secret"
    private const val CHECK_LABEL = "gallium/v1/device-check"

    /**
     * The secret for the vault. [vaultExists]: a vault is already on disk, so the secret must be the one it was made
     * with.
     */
    fun get(context: Context, vaultExists: Boolean): ByteArray {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(ALIAS, null) as SecretKey?
        val key = existing ?: create(context, keyStore)
        val file = AtomicFile(checkFile(context))
        val stored = if (file.baseFile.exists()) runCatching { file.readFully() }.getOrNull() else null
        val verdict = DeviceCheck.verdict(stored, mac(key, CHECK_LABEL), keyIsNew = existing == null, vaultExists = vaultExists)
        verdict.save?.let { bytes -> write(file, bytes) }
        if (verdict.lost) throw WalletUnreadableException()
        return mac(key, LABEL)
    }

    /** Where the check value is kept: with the real wallet's files, the same name in every install. */
    private fun checkFile(context: Context) = File(File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).apply { mkdirs() }, "device")

    private fun mac(key: SecretKey, label: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(key)
        doFinal(label.encodeToByteArray())
    }

    private fun write(file: AtomicFile, bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun create(context: Context, keyStore: KeyStore): SecretKey {
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val deviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        return try {
            generate(strongBox, deviceSecure)
        } catch (_: StrongBoxUnavailableException) {
            // A failed first try can leave a half-made entry behind: start clean.
            if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
            generate(strongBox = false, deviceSecure)
        } catch (_: ProviderException) {
            // Some StrongBox chips have no HMAC-SHA256, or report a broken StrongBox this way.
            if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
            generate(strongBox = false, deviceSecure)
        }
    }

    private fun generate(strongBox: Boolean, deviceSecure: Boolean): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        .apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setIsStrongBoxBacked(strongBox)
                    // Only a new key gets this: the one an existing vault was made with must stay as it is.
                    .apply { if (keysNeedUnlockedDevice(Build.VERSION.SDK_INT, deviceSecure)) setUnlockedDeviceRequired(true) }
                    .build(),
            )
        }
        .generateKey()
}

/**
 * Whether a PIN key is made to work only while the phone is unlocked, so that with the phone locked even someone who
 * can run code as the app can't try PINs. Only when the phone has a screen lock, and from Android 13 (checked on 16;
 * Keystore on 12 is less predictable here).
 */
internal fun keysNeedUnlockedDevice(sdk: Int, deviceSecure: Boolean): Boolean =
    sdk >= Build.VERSION_CODES.TIRAMISU && deviceSecure

/** Decides, without the Keystore, whether the device key still is the one the vault was made with. */
internal object DeviceCheck {
    /** [lost]: the vault can't be opened with this key. [save]: what to write as the check value, if anything. */
    class Verdict(val lost: Boolean, val save: ByteArray?)

    /**
     * [stored]: the saved check value (null if none), [current]: the check value of the key in the Keystore now,
     * [keyIsNew]: that key was made just now, [vaultExists]: a vault file is already on disk.
     */
    fun verdict(stored: ByteArray?, current: ByteArray, keyIsNew: Boolean, vaultExists: Boolean): Verdict = when {
        // No vault yet: the key there is now is the one the vault will be made with.
        !vaultExists -> Verdict(lost = false, save = current)
        stored != null -> Verdict(lost = !MessageDigest.isEqual(stored, current), save = null)
        // A vault, but the key was only made now: the vault's own key is gone. A value no key gives is saved, so the
        // answer stays the same after a restart (when the new key no longer looks new).
        keyIsNew -> Verdict(lost = true, save = ByteArray(current.size))
        // A vault made before the check value existed: take the key as it is.
        else -> Verdict(lost = false, save = current)
    }
}
