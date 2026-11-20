package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Usdc
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class SwapQuoteTest {

    @Test fun `selling USDC pays pool units and buys EURC`() {
        val quote = SwapQuoter.of(Asset.USDC, Asset.USDC.parse("1")!!, BigInteger.valueOf(896_853))
        assertEquals(Asset.EURC, quote.get)
        assertEquals(BigInteger.valueOf(896_853), quote.amountOut.units)
        // 0.2 % off, rounded down: 896_853 * 0.998 = 895_059.294.
        assertEquals(BigInteger.valueOf(895_059), quote.minOut.units)
        assertEquals(6, quote.amountOut.decimals)
    }

    @Test fun `buying USDC comes back in native 18 decimals`() {
        val quote = SwapQuoter.of(Asset.EURC, Asset.EURC.parse("1")!!, BigInteger.valueOf(1_114_900))
        assertEquals(Asset.USDC, quote.get)
        assertEquals(Usdc.NATIVE_DECIMALS, quote.amountOut.decimals)
        assertEquals(BigInteger.valueOf(1_114_900).multiply(BigInteger.TEN.pow(12)), quote.amountOut.units)
    }

    @Test fun `USDC sold is cut to pool units, the dust stays in the wallet`() {
        val withDust = app.gallium.wallet.core.chain.TokenAmount(BigInteger.TEN.pow(18) + BigInteger.valueOf(999_999_999_999L), 18)
        assertEquals(BigInteger.valueOf(1_000_000), SwapQuoter.poolUnits(Asset.USDC, withDust))
        assertEquals(BigInteger.valueOf(2_500_000), SwapQuoter.poolUnits(Asset.EURC, Asset.EURC.parse("2.5")!!))
    }

    @Test fun `USYC has nothing to swap with`() {
        assertEquals(null, Asset.USYC.swapPartner())
        assertEquals(Asset.EURC, Asset.USDC.swapPartner())
        assertEquals(Asset.USDC, Asset.EURC.swapPartner())
    }
}
