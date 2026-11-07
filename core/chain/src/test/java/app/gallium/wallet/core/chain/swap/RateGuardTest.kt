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
}
