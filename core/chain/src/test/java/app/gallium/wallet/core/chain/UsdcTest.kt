package app.gallium.wallet.core.chain

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class UsdcTest {

    private fun native(units: String) = TokenAmount(BigInteger(units), Usdc.NATIVE_DECIMALS)
    private fun erc20(units: String) = TokenAmount(BigInteger(units), Usdc.ERC20_DECIMALS)

    /** Live values from Arc testnet: eth_getBalance vs balanceOf on 0x3600…0000 for the same address. */
    @Test
    fun matchesTestnetBalances() {
        assertEquals(erc20("31029532"), Usdc.nativeToErc20(native("31029532151696765050")))
        assertEquals(native("151696765050"), Usdc.dust(native("31029532151696765050")))
    }

    @Test
    fun oneDollarBothWays() {
        assertEquals(erc20("1000000"), Usdc.nativeToErc20(native("1000000000000000000")))
        assertEquals(native("1000000000000000000"), Usdc.erc20ToNative(erc20("1000000")))
    }

    @Test
    fun dustBelowOneMicroDollarRoundsDownToZero() {
        assertEquals(erc20("0"), Usdc.nativeToErc20(native("999999999999")))
        assertEquals(erc20("1"), Usdc.nativeToErc20(native("1000000000000")))
        assertEquals(erc20("1"), Usdc.nativeToErc20(native("1999999999999")))
    }

    @Test
    fun zero() {
        assertEquals(erc20("0"), Usdc.nativeToErc20(native("0")))
        assertEquals(native("0"), Usdc.erc20ToNative(erc20("0")))
    }

    @Test
    fun erc20RoundTripIsExact() {
        listOf("0", "1", "999999", "1000000", "123456789012345", "340282366920938463463374607431768211455").forEach {
            assertEquals(erc20(it), Usdc.nativeToErc20(Usdc.erc20ToNative(erc20(it))))
        }
    }

    @Test
    fun largestNativeAmountConverts() {
        val maxUint256 = BigInteger.TWO.pow(256) - BigInteger.ONE
        val converted = Usdc.nativeToErc20(TokenAmount(maxUint256, 18))
        assertEquals(maxUint256 / BigInteger.TEN.pow(12), converted.units)
    }

    @Test(expected = IllegalArgumentException::class)
    fun erc20ToNativeOverflowIsRejected() {
        // Fits in uint256 with 6 decimals, but not after scaling to 18.
        Usdc.erc20ToNative(TokenAmount(BigInteger.TWO.pow(255), 6))
    }

    @Test(expected = IllegalArgumentException::class)
    fun wrongDecimalsAreRejected() {
        Usdc.nativeToErc20(erc20("1000000"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun wrongDecimalsAreRejectedTheOtherWay() {
        Usdc.erc20ToNative(native("1000000"))
    }
}
