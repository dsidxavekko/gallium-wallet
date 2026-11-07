package app.gallium.wallet.core.chain.fuzz

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.HexQuantity
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.fuzz.Fuzz
import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsers for numbers and bytes that come from the network or from what a person typed. */
class ParserFuzzTest {

    @Test
    fun hexDecodeAcceptsOnlyRealHexAndRoundTrips() = Fuzz.run("hex-decode") { random ->
        val text = if (random.nextBoolean()) "0x" + Fuzz.hex(random) else Fuzz.text(random)
        val bytes = try {
            Hex.decode(text)
        } catch (_: IllegalArgumentException) {
            return@run
        }
        assertEquals(text.lowercase(), Hex.encode(bytes))
    }

    @Test
    fun hexQuantityAcceptsOnlyRealQuantitiesAndRoundTrips() = Fuzz.run("hex-quantity") { random ->
        val text = if (random.nextBoolean()) "0x" + Fuzz.hex(random, 70) else Fuzz.text(random)
        val value = try {
            HexQuantity.parse(text)
        } catch (_: IllegalArgumentException) {
            return@run
        }
        assertTrue(value.signum() >= 0 && value.bitLength() <= 256)
        assertEquals(value, HexQuantity.parse(HexQuantity.format(value)))
    }

    @Test
    fun aTypedAmountIsEitherExactOrRefused() = Fuzz.run("typed-amount") { random ->
        val decimals = random.nextInt(0, 19)
        val digits = "0123456789"
        val text = when (random.nextInt(3)) {
            0 -> Fuzz.text(random, 24)
            1 -> Fuzz.text(random, 12, digits) + (if (random.nextBoolean()) "." else "") + Fuzz.text(random, 24, digits)
            else -> Fuzz.mutate(random, "12.5")
        }
        val parsed = TokenAmount.parse(text, decimals) ?: return@run
        // Accepted text is plain digits with at most one dot, and the value is exactly what was typed.
        assertTrue(text.matches(Regex("[0-9]*\\.?[0-9]*")))
        val typed = if (text.endsWith(".")) text + "0" else if (text.startsWith(".")) "0$text" else text
        assertEquals(0, BigDecimal(typed).compareTo(parsed.toBigDecimal()))
        assertTrue(text.substringAfter('.', "").length <= decimals)
    }

    @Test
    fun typedAmountsBeyondTheLimitAreRefusedNotWrapped() {
        assertNull(TokenAmount.parse("9".repeat(80), 6))
        assertNull(TokenAmount.parse("1." + "0".repeat(7), 6))
    }

    @Test
    fun usdcConversionNeverLosesOrInventsMoney() = Fuzz.run("usdc-conversion") { random ->
        val native = TokenAmount(Fuzz.uint256(random), Usdc.NATIVE_DECIMALS)
        val erc20 = Usdc.nativeToErc20(native)
        val dust = Usdc.dust(native)
        assertTrue("dust is below one ERC-20 unit", dust.units < BigInteger.TEN.pow(12))
        // What the ERC-20 side can move, plus the dust, is exactly the native balance: nothing lost, nothing invented.
        assertEquals(native.units, Usdc.erc20ToNative(erc20).units + dust.units)
        assertTrue(Usdc.erc20ToNative(erc20) <= native)
    }

    @Test
    fun erc20ToNativeIsExactOrRefusedWhenItWouldOverflow() = Fuzz.run("usdc-erc20-to-native") { random ->
        val erc20 = TokenAmount(Fuzz.uint256(random), Usdc.ERC20_DECIMALS)
        val native = try {
            Usdc.erc20ToNative(erc20)
        } catch (_: IllegalArgumentException) {
            // Doesn't fit in 256 bits once multiplied by 10^12: refused instead of wrapping.
            assertTrue((erc20.units * BigInteger.TEN.pow(12)).bitLength() > 256)
            return@run
        }
        assertEquals(erc20, Usdc.nativeToErc20(native))
    }

    @Test
    fun abiReadersNeverThrowOnHostileReturnData() = Fuzz.run("abi-readers") { random ->
        val data = hostileReturnData(random)
        // These are documented to answer null for data they can't read, so none of them may throw.
        Abi.string(data)
        Abi.revertReason(data)
        Abi.selector(data)
    }

    @Test
    fun abiStringReturnsOnlyTextThatIsReallyInTheData() = Fuzz.run("abi-string-content") { random ->
        val text = Fuzz.text(random, 40, "abcdefghijklmnopqrstuvwxyz ")
        val encoded = Fuzz.word(BigInteger.valueOf(32)) + Fuzz.word(BigInteger.valueOf(text.length.toLong())) +
            text.encodeToByteArray().let { it + ByteArray((32 - it.size % 32) % 32) }
        assertEquals(text, Abi.string(encoded) ?: "")
    }

    /** Return data of a malicious token: well-formed words with edge-case numbers where an offset or length goes. */
    private fun hostileReturnData(random: kotlin.random.Random): ByteArray = when (random.nextInt(3)) {
        0 -> Fuzz.bytes(random, 200)
        1 -> (0..random.nextInt(6)).map { Fuzz.word(Fuzz.uint256(random)) }.reduce(ByteArray::plus)
        else -> {
            val header = Fuzz.word(Fuzz.uint256(random)) + Fuzz.word(Fuzz.uint256(random))
            header + Fuzz.bytes(random, 120)
        }
    }
}
