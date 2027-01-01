package app.gallium.wallet.core.data

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Turns the password of a phrase backup into a 256-bit key with PBKDF2-HMAC-SHA256. (The PIN uses Argon2id: [PinSlot].) */
internal object PasswordKdf {
    const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    fun derive(password: CharArray, salt: ByteArray, iterations: Int, keyBits: Int = KEY_BITS): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, keyBits)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
