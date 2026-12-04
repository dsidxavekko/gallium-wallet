package app.gallium.wallet.core.data

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The duress vault's device secret: 32 bytes that never leave this phone, so a copy of the vault file cannot be
 * brute-forced elsewhere. It is an HMAC, by a Keystore key (StrongBox when the phone has one), of a fixed label. The
 * same for every wallet profile, and made on first use whether or not a decoy is ever set up, so it says nothing.
 */
internal object DeviceSecret {
    private const val ALIAS = "gallium_device"
    private const val LABEL = "duress/v1/device-secret"

    fun get(context: Context): ByteArray {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(ALIAS, null) as SecretKey? ?: create(context, keyStore)
        return Mac.getInstance("HmacSHA256").run {
            init(key)
            doFinal(LABEL.encodeToByteArray())
        }
    }

    private fun create(context: Context, keyStore: KeyStore): SecretKey {
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        return try {
            generate(strongBox)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        } catch (_: ProviderException) {
            // Some StrongBox chips have no HMAC-SHA256, or report a broken StrongBox this way.
            if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        .apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setIsStrongBoxBacked(strongBox)
                    .build(),
            )
        }
        .generateKey()
}
