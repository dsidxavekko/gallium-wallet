package app.gallium.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class Argon2idTest {

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** RFC 9106, section 5.3. */
    @Test
    fun rfc9106Vector() {
        val tag = Argon2id.derive(
            password = ByteArray(32) { 1 },
            salt = ByteArray(16) { 2 },
            cost = Argon2id.Cost(memoryKib = 32, passes = 3, lanes = 4),
            secret = ByteArray(8) { 3 },
            additional = ByteArray(12) { 4 },
        )
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", tag.hex())
    }

    @Test
    fun saltAndPasswordBothChangeTheKey() {
        val cost = Argon2id.Cost(memoryKib = 64, passes = 1, lanes = 1)
        val key = Argon2id.derive("482915".encodeToByteArray(), ByteArray(16) { 1 }, cost).hex()
        assertNotEquals(key, Argon2id.derive("482915".encodeToByteArray(), ByteArray(16) { 2 }, cost).hex())
        assertNotEquals(key, Argon2id.derive("482916".encodeToByteArray(), ByteArray(16) { 1 }, cost).hex())
    }
}
