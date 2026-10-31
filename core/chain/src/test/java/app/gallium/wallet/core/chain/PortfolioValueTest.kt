package app.gallium.wallet.core.chain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioValueTest {
    private val usdc = TokenAmount.parse("1284.5", Usdc.NATIVE_DECIMALS)!!
    private val eurc = TokenAmount.parse("250", 6)!!
    private val usyc = TokenAmount.parse("12.5", 6)!!
    private val rate = BigDecimal("1.1172")

    @Test
    fun onlyDollarsIsExactAndNotConverted() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to Asset.EURC.zero()), rate)
        assertEquals(0, BigDecimal("1284.5").compareTo(total.usd))
        assertFalse(total.converted)
        assertTrue(total.left.isEmpty())
    }

    @Test
    fun eurosCountAtTheRate() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), rate)
        assertEquals(0, BigDecimal("1563.8").compareTo(total.usd))
        assertTrue(total.converted)
        assertEquals("≈ $1,563.80", DollarFormat.approx(total.usd))
    }

    @Test
    fun withoutARateEurosAreLeftOut() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), null)
        assertEquals(setOf(Asset.EURC), total.left)
        assertFalse(total.converted)
    }

    @Test
    fun usycIsNeverGuessed() {
        assertNull(PortfolioValue.usd(Asset.USYC, usyc, rate))
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.USYC to usyc), rate)
        assertEquals(setOf(Asset.USYC), total.left)
        assertEquals(0, BigDecimal("1284.5").compareTo(total.usd))
    }

    @Test
    fun convertedValuesRoundDown() {
        // 0.01 € × 1.1172 = $0.011172 → shown as $0.01, never rounded up.
        val cent = PortfolioValue.usd(Asset.EURC, TokenAmount.parse("0.01", 6)!!, rate)!!
        assertEquals("≈ $0.01", DollarFormat.approx(cent))
        // 1/3 of a cent less than $0.02 still shows $0.01.
        assertEquals("$0.01", DollarFormat.balance(BigDecimal("0.019999")))
    }

    @Test
    fun uint256SizedBalancesDoNotOverflow() {
        val huge = TokenAmount((java.math.BigInteger.ONE.shiftLeft(256)).subtract(java.math.BigInteger.ONE), 6)
        val value = PortfolioValue.usd(Asset.EURC, huge, rate)!!
        assertTrue(value.signum() > 0)
    }
}
