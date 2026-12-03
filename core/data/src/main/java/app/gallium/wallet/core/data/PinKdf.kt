package app.gallium.wallet.core.data

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Turns the PIN into a 256-bit key with PBKDF2-HMAC-SHA256. */
internal object PinKdf {
    /** Slows down each guess. The result is also wrapped by a Keystore key, so guesses only work on this device. */
    const val ITERATIONS = 210_000
    const val SALT_BYTES = 16

    /** The most a stored slot may ask for: a damaged or tampered file must not be able to hang the PIN screen. */
    const val MAX_ITERATIONS = 2_000_000
    private const val KEY_BITS = 256

    fun derive(pin: CharArray, salt: ByteArray, iterations: Int = ITERATIONS, keyBits: Int = KEY_BITS): ByteArray {
        val spec = PBEKeySpec(pin, salt, iterations, keyBits)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
