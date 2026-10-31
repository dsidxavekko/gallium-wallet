package app.gallium.wallet.core.chain

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class HexQuantityTest {

    @Test
    fun parsesRpcValues() {
        assertEquals(BigInteger.valueOf(5_042_002), HexQuantity.parse("0x4cef52"))
        assertEquals(BigInteger.ZERO, HexQuantity.parse("0x0"))
        assertEquals(BigInteger.TWO.pow(256) - BigInteger.ONE, HexQuantity.parse("0x" + "f".repeat(64)))
    }

    @Test
    fun formats() {
        assertEquals("0x0", HexQuantity.format(BigInteger.ZERO))
        assertEquals("0x4cef52", HexQuantity.format(BigInteger.valueOf(5_042_002)))
    }

    @Test
    fun rejectsMalformed() {
        listOf("", "0x", "4cef52", "0xg1", "0x" + "f".repeat(65), "-0x1").forEach {
            try {
                HexQuantity.parse(it)
                throw AssertionError("Accepted $it")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
