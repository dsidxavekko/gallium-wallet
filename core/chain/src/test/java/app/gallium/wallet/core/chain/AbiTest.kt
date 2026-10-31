package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from ethers.js v6 `Interface.encodeFunctionData` / `AbiCoder.encode`. */
class AbiTest {

    private val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val owner = EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33")

    @Test
    fun approveZero() = assertEquals(
        "0x095ea7b300000000000000000000000073742278c31a76dbb0d2587d03ef92e6e2141023" +
            "0000000000000000000000000000000000000000000000000000000000000000",
        Hex.encode(Erc20.approve(spender, BigInteger.ZERO)),
    )

    @Test
    fun approveMax() = assertEquals(
        "0x095ea7b300000000000000000000000073742278c31a76dbb0d2587d03ef92e6e2141023" +
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
        Hex.encode(Erc20.approve(spender, Abi.MAX_UINT256)),
    )

    @Test
    fun allowanceCall() = assertEquals(
        "0xdd62ed3e000000000000000000000000e8df59a37373608a64e77b94b1979dacb8ff8a33" +
            "00000000000000000000000073742278c31a76dbb0d2587d03ef92e6e2141023",
        Hex.encode(Erc20.allowance(owner, spender)),
    )

    @Test
    fun decodesStringResult() {
        val encoded = Hex.decode(
            "0x0000000000000000000000000000000000000000000000000000000000000020" +
                "0000000000000000000000000000000000000000000000000000000000000004" +
                "5553444300000000000000000000000000000000000000000000000000000000",
        )
        assertEquals("USDC", Abi.string(encoded))
    }

    @Test
    fun decodesBytes32Symbol() {
        val word = "MKR".toByteArray() + ByteArray(29)
        assertEquals("MKR", Abi.string(word))
    }

    @Test
    fun malformedStringIsNull() {
        assertNull(Abi.string(ByteArray(0)))
        assertNull(Abi.string(Abi.word(BigInteger.valueOf(9999)) + Abi.word(BigInteger.ONE)))
    }

    @Test
    fun revertReason() {
        val data = Hex.decode(
            "0x08c379a00000000000000000000000000000000000000000000000000000000000000020" +
                "000000000000000000000000000000000000000000000000000000000000002645524332303a207472616e73666572" +
                "20616d6f756e7420657863656564732062616c616e63650000000000000000000000000000000000000000000000000000",
        )
        assertEquals("ERC20: transfer amount exceeds balance", Abi.revertReason(data))
        assertNull(Abi.revertReason(Hex.decode("0x4e487b71" + "00".repeat(32)))) // Panic(uint256)
    }

    @Test
    fun addressWordIsChecksummed() {
        assertEquals(owner, Abi.address(Abi.word(owner)))
    }

    @Test
    fun unlimitedThreshold() {
        assertTrue(Erc20.isUnlimited(Abi.MAX_UINT256))
        assertTrue(Erc20.isUnlimited(Abi.MAX_UINT256 - BigInteger.valueOf(46_103))) // a partly used max approval
        assertTrue(!Erc20.isUnlimited(BigInteger.TEN.pow(30)))
    }

    @Test
    fun hexRoundTrip() {
        assertEquals("0x00ff10", Hex.encode(Hex.decode("0x00FF10")))
        assertEquals(0, Hex.decode("0x").size)
    }
}
