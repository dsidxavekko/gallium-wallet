package app.gallium.wallet.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PasswordKdfTest {

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** RFC 7914 §11, PBKDF2-HMAC-SHA256 test vectors. */
    @Test
    fun rfc7914Vector1() {
        val key = PasswordKdf.derive("passwd".toCharArray(), "salt".toByteArray(), iterations = 1, keyBits = 512)
        assertEquals(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
            key.hex(),
        )
    }

    @Test
    fun rfc7914Vector2() {
        val key = PasswordKdf.derive("Password".toCharArray(), "NaCl".toByteArray(), iterations = 80_000, keyBits = 512)
        assertEquals(
            "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56" +
                "a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d",
            key.hex(),
        )
    }

    /** Cross-checked with Python hashlib.pbkdf2_hmac with 210,000 rounds. */
    @Test
    fun a256BitKey() {
        val key = PasswordKdf.derive("123790".toCharArray(), "gallium-salt-16b".toByteArray(), iterations = 210_000)
        assertEquals(32, key.size)
        assertEquals("7d3a24ab1f97d0b152543b6480b60cfffeed40f8945385153431c68270eed039", key.hex())
    }

    @Test
    fun differentSaltGivesDifferentKey() {
        val a = PasswordKdf.derive("123790".toCharArray(), ByteArray(16) { 1 }, iterations = 1000)
        val b = PasswordKdf.derive("123790".toCharArray(), ByteArray(16) { 2 }, iterations = 1000)
        assertNotEquals(a.hex(), b.hex())
    }
}
