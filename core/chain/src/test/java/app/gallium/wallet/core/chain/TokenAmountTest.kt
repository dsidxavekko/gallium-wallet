package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenAmountTest {

    private fun parse(text: String, decimals: Int = 6) = TokenAmount.parse(text, decimals)

    @Test
    fun parsesTypedAmounts() {
        assertEquals(BigInteger("12000000"), parse("12")!!.units)
        assertEquals(BigInteger("12500000"), parse("12.5")!!.units)
        assertEquals(BigInteger("500000"), parse(".5")!!.units)
        assertEquals(BigInteger("12000000"), parse("12.")!!.units)
        assertEquals(BigInteger("1"), parse("0.000001")!!.units)
        assertEquals(BigInteger("0"), parse("0")!!.units)
        assertEquals(BigInteger("7"), parse("007", decimals = 0)!!.units)
        assertEquals(BigInteger("1000000000000000000"), parse("1", decimals = 18)!!.units)
    }

    @Test
    fun refusesInsteadOfRounding() {
        assertNull(parse("0.0000001"))
        assertNull(parse("1.5", decimals = 0))
    }

    @Test
    fun refusesNonPlainNumbers() {
        listOf("", ".", "-1", "+1", "1e6", "1,5", "1 000", "1.2.3", " 1", "١", "0x10", "NaN", "Infinity").forEach {
            assertNull(it, parse(it))
        }
    }

    @Test
    fun refusesMoreThanUint256() {
        val max = BigInteger.TWO.pow(256) - BigInteger.ONE
        assertEquals(max, parse(max.toString(), decimals = 0)!!.units)
        assertNull(parse((max + BigInteger.ONE).toString(), decimals = 0))
    }

    @Test
    fun exactDecimalValue() {
        assertEquals(BigDecimal("1.500000"), TokenAmount(BigInteger("1500000"), 6).toBigDecimal())
        assertEquals(
            BigDecimal("31.029532151696765050"),
            TokenAmount(BigInteger("31029532151696765050"), 18).toBigDecimal(),
        )
    }

    @Test
    fun addAndCompare() {
        val a = TokenAmount(BigInteger("100"), 6)
        val b = TokenAmount(BigInteger("250"), 6)
        assertEquals(BigInteger("350"), (a + b).units)
        assertTrue(a < b)
        assertTrue(TokenAmount.zero(6).isZero)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeIsRejected() {
        TokenAmount(BigInteger("-1"), 6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mixingDecimalsIsRejected() {
        TokenAmount(BigInteger.ONE, 6) + TokenAmount(BigInteger.ONE, 18)
    }
}
