package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateGuardTest {

    // ECB: 1 euro = 1.1150 dollars, so 1 USDC fairly buys about 0.8969 EURC.
    private val ecb = BigDecimal("1.1150")

    private fun usdcToEurc(pay: String, outUnits: Long) =
        SwapQuoter.of(Asset.USDC, requireNotNull(Asset.USDC.parse(pay)), BigInteger.valueOf(outUnits))

    private fun eurcToUsdc(pay: String, outUnits: Long) =
        SwapQuoter.of(Asset.EURC, requireNotNull(Asset.EURC.parse(pay)), BigInteger.valueOf(outUnits))

    @Test fun `a fair price passes`() {
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", 89_650_000), ecb))
        assertEquals(RateCheck.Ok, RateGuard.check(eurcToUsdc("100", 111_300_000), ecb))
    }

    @Test fun `a price slightly worse than fair still passes`() {
        // 0.5 % worse.
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", 89_237_000), ecb))
    }

    @Test fun `the one percent line is exact`() {
        // Fair for 99 USDC is 99 / 1.115 = 88.78923...; 99 % of fair is 87.9013..: units 87_901_345 is just under.
        val fair99 = BigDecimal("100").divide(ecb, 12, java.math.RoundingMode.HALF_EVEN).multiply(BigDecimal("0.99"))
        val unitsAtLine = fair99.movePointRight(6).setScale(0, java.math.RoundingMode.CEILING).toLong()
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", unitsAtLine), ecb))
        assertTrue(RateGuard.check(usdcToEurc("100", unitsAtLine - 1), ecb) is RateCheck.BadRate)
    }

    @Test fun `testnet's drained pool is blocked`() {
        // 1 USDC -> 0.10 EURC.
        val check = RateGuard.check(usdcToEurc("1", 100_000), ecb)
        check as RateCheck.BadRate
        assertTrue(check.poolRate < check.fairRate)
    }

    @Test fun `the guard also works selling EURC`() {
        assertTrue(RateGuard.check(eurcToUsdc("100", 90_000_000), ecb) is RateCheck.BadRate)
    }

    @Test fun `without a reference rate nothing passes`() {
        assertEquals(RateCheck.NoReferenceRate, RateGuard.check(usdcToEurc("1", 896_000), null))
        assertEquals(RateCheck.NoReferenceRate, RateGuard.check(usdcToEurc("1", 896_000), BigDecimal.ZERO))
    }

    // The pool answers 0.8965 EURC for one USDC, which is fair against the ECB rate above.
    private val small = usdcToEurc("1", 896_500)

    // A deliberately loose reference (1 euro = 1.20 dollars) so the impact check, not the ECB check, decides.
    private val looseEcb = BigDecimal("1.20")

    @Test fun `a big swap at almost the small-swap price passes`() {
        // 100 USDC at 0.8960 each: about 0.06 % worse than the small swap.
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", 89_600_000), ecb, small))
    }

    @Test fun `a swap that moves the price too far is blocked even when the ECB rate would pass`() {
        // 0.8870 per USDC is 1.1 % under the small swap; against a loose ECB rate (1 euro = 1.20 dollars) it is fine.
        val check = RateGuard.check(usdcToEurc("100", 88_700_000), looseEcb, small)
        check as RateCheck.BigImpact
        assertTrue(check.poolRate < check.smallSwapRate)
    }

    @Test fun `the impact line is exact`() {
        // 99 % of 0.8965 is 0.887535 per USDC: 100 USDC -> 88_753_500 units is on the line.
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", 88_753_500), looseEcb, small))
        assertTrue(RateGuard.check(usdcToEurc("100", 88_753_499), looseEcb, small) is RateCheck.BigImpact)
    }

    @Test fun `a bad ECB rate is reported before the impact`() {
        assertTrue(RateGuard.check(usdcToEurc("100", 80_000_000), ecb, small) is RateCheck.BadRate)
    }

    @Test fun `the impact check works selling EURC`() {
        val smallEurc = eurcToUsdc("1", 1_115_000)
        val ecbLow = BigDecimal("1.10")
        assertEquals(RateCheck.Ok, RateGuard.check(eurcToUsdc("100", 111_400_000), ecbLow, smallEurc))
        assertTrue(RateGuard.check(eurcToUsdc("100", 110_300_000), ecbLow, smallEurc) is RateCheck.BigImpact)
    }

    @Test fun `no small-swap answer means only the ECB check runs`() {
        assertEquals(RateCheck.Ok, RateGuard.check(usdcToEurc("100", 88_700_000), looseEcb, null))
    }
}
