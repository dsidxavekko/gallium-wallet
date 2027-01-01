package app.gallium.wallet.core.crypto

import org.junit.Assert.assertThrows
import org.junit.Test

class RequireRandomTest {

    @Test
    fun constantEntropyIsRefused() {
        for (size in listOf(16, 32)) {
            assertThrows(IllegalStateException::class.java) { requireRandom(ByteArray(size)) }
            assertThrows(IllegalStateException::class.java) { requireRandom(ByteArray(size) { -1 }) }
        }
        assertThrows(IllegalStateException::class.java) { requireRandom(ByteArray(0)) }
    }

    @Test
    fun oneDifferentByteIsEnough() {
        requireRandom(ByteArray(16).also { it[15] = 1 })
        requireRandom(ByteArray(32).also { it[0] = 1 })
    }
}
