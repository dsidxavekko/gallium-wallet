package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.BigInteger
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
        assertEquals(0, BigDecimal("1284.5").compareTo(total.value))
        assertFalse(total.converted)
        assertTrue(total.left.isEmpty())
    }

    @Test
    fun eurosCountAtTheRate() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), rate)
        assertEquals(0, BigDecimal("1563.8").compareTo(total.value))
        assertTrue(total.converted)
        assertEquals("≈ $1,563.80", FiatFormat.approx(Fiat.USD, total.value))
    }

    @Test
    fun inEurosDollarsAreDividedByTheRate() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), rate, Fiat.EUR)
        // 1,284.50 / 1.1172 = 1,149.749…; + 250 = 1,399.749… → €1,399.74 (rounded down).
        assertEquals("≈ €1,399.74", FiatFormat.approx(Fiat.EUR, total.value))
        assertTrue(total.converted)
    }

    @Test
    fun onlyEurosInEurosIsExact() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to Asset.USDC.zero(), Asset.EURC to eurc), null, Fiat.EUR)
        assertEquals("€250.00", FiatFormat.balance(Fiat.EUR, total.value))
        assertFalse(total.converted)
        assertTrue(total.left.isEmpty())
    }

    @Test
    fun needsRateOnlyForTheOtherCurrency() {
        val dollarsOnly = mapOf(Asset.USDC to usdc, Asset.EURC to Asset.EURC.zero(), Asset.USYC to usyc)
        assertFalse(PortfolioValue.needsRate(dollarsOnly, Fiat.USD))
        assertTrue(PortfolioValue.needsRate(dollarsOnly, Fiat.EUR))
        val eurosOnly = mapOf(Asset.USDC to Asset.USDC.zero(), Asset.EURC to eurc)
        assertTrue(PortfolioValue.needsRate(eurosOnly, Fiat.USD))
        assertFalse(PortfolioValue.needsRate(eurosOnly, Fiat.EUR))
    }

    @Test
    fun withoutARateTheOtherCurrencyIsLeftOut() {
        assertEquals(setOf(Asset.EURC), PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), null).left)
        assertEquals(setOf(Asset.USDC), PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), null, Fiat.EUR).left)
    }

    @Test
    fun usycIsNeverGuessed() {
        assertNull(PortfolioValue.value(Asset.USYC, usyc, rate))
        assertNull(PortfolioValue.value(Asset.USYC, usyc, rate, Fiat.EUR))
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.USYC to usyc), rate)
        assertEquals(setOf(Asset.USYC), total.left)
        assertEquals(0, BigDecimal("1284.5").compareTo(total.value))
    }

    @Test
    fun aZeroRateIsNeverUsed() {
        assertNull(PortfolioValue.value(Asset.USDC, usdc, BigDecimal.ZERO, Fiat.EUR))
    }

    @Test
    fun convertedValuesRoundDown() {
        // €0.01 × 1.1172 = $0.011172 → $0.01, never rounded up.
        val cent = PortfolioValue.value(Asset.EURC, TokenAmount.parse("0.01", 6)!!, rate)!!
        assertEquals("≈ $0.01", FiatFormat.approx(Fiat.USD, cent))
        // $0.02 / 1.1172 = €0.0179… → €0.01.
        val euroCent = PortfolioValue.value(Asset.USDC, TokenAmount.parse("0.02", Usdc.NATIVE_DECIMALS)!!, rate, Fiat.EUR)!!
        assertEquals("€0.01", FiatFormat.balance(Fiat.EUR, euroCent))
    }

    @Test
    fun uint256SizedBalancesDoNotOverflow() {
        val huge = TokenAmount(BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE), Usdc.NATIVE_DECIMALS)
        assertTrue(PortfolioValue.value(Asset.USDC, huge, rate, Fiat.EUR)!!.signum() > 0)
        assertTrue(PortfolioValue.value(Asset.EURC, TokenAmount(huge.units, 6), rate)!!.signum() > 0)
    }

    private val perUsd = BigDecimal("22.346")

    @Test
    fun inAnotherCurrencyDollarsAndEurosAreBothConverted() {
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.EURC to eurc), rate, Fiat.CZK, perUsd)
        // (1,284.50 + 250 × 1.1172) × 22.346 = 1,563.80 × 22.346 = 34,944.67…
        assertEquals("≈ 34,944.67 Kč", FiatFormat.approx(Fiat.CZK, total.value))
        assertTrue(total.converted)
        assertTrue(total.left.isEmpty())
    }

    @Test
    fun inAnotherCurrencyEvenOnlyDollarsNeedTheRate() {
        val held = mapOf(Asset.USDC to usdc, Asset.EURC to Asset.EURC.zero())
        assertTrue(PortfolioValue.needsRate(held, Fiat.PLN))
        assertFalse(PortfolioValue.ratesKnown(held, null, Fiat.PLN, null))
        // Dollars alone don't need the euro rate.
        assertTrue(PortfolioValue.ratesKnown(held, null, Fiat.PLN, BigDecimal("4.08")))
        assertNull(PortfolioValue.value(Asset.USDC, usdc, null, Fiat.PLN, null))
    }

    @Test
    fun inAnotherCurrencyEurosNeedBothRates() {
        val held = mapOf(Asset.USDC to Asset.USDC.zero(), Asset.EURC to eurc)
        assertFalse(PortfolioValue.ratesKnown(held, null, Fiat.SEK, BigDecimal("10.25")))
        assertFalse(PortfolioValue.ratesKnown(held, rate, Fiat.SEK, null))
        assertTrue(PortfolioValue.ratesKnown(held, rate, Fiat.SEK, BigDecimal("10.25")))
        assertNull(PortfolioValue.value(Asset.EURC, eurc, null, Fiat.SEK, BigDecimal("10.25")))
    }

    @Test
    fun usycIsNeverCountedInAnyCurrency() {
        assertNull(PortfolioValue.value(Asset.USYC, usyc, rate, Fiat.HUF, BigDecimal("341.5")))
        val total = PortfolioValue.total(mapOf(Asset.USDC to usdc, Asset.USYC to usyc), rate, Fiat.HUF, BigDecimal("341.5"))
        assertEquals(setOf(Asset.USYC), total.left)
    }

    @Test
    fun usdAndEuroKeepTheirOldRules() {
        assertTrue(PortfolioValue.ratesKnown(mapOf(Asset.USDC to usdc), null, Fiat.USD, null))
        assertFalse(PortfolioValue.ratesKnown(mapOf(Asset.EURC to eurc), null, Fiat.USD, BigDecimal("22")))
        assertEquals(Fiat.entries.filter { it.native == null }.map { it.name }.toSet(), setOf("CZK", "DKK", "HUF", "PLN", "RON", "SEK", "UAH"))
    }

    @Test
    fun currenciesAreWrittenWithTheirSymbols() {
        val amount = BigDecimal("1234.567")
        assertEquals("₴1,234.56", FiatFormat.balance(Fiat.UAH, amount))
        assertEquals("1,234.56 Kč", FiatFormat.balance(Fiat.CZK, amount))
        assertEquals("1,234.56 zł", FiatFormat.balance(Fiat.PLN, amount))
        assertEquals("1,234.56 Ft", FiatFormat.balance(Fiat.HUF, amount))
        assertEquals("1,234.56 lei", FiatFormat.balance(Fiat.RON, amount))
        assertEquals("1,234.56 kr", FiatFormat.balance(Fiat.SEK, amount))
        assertEquals("≈ 1,234.56 kr", FiatFormat.approx(Fiat.DKK, amount))
        assertEquals("€1,234.56", FiatFormat.balance(Fiat.EUR, amount))
    }
}
