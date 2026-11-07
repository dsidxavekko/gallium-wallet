package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDecoderTest {

    private val token = Usdc.ERC20_ADDRESS
    private val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val owner = EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33")
    private val zero = TokenAmount.zero(18)

    @Test
    fun plainTransfer() {
        val one = Usdc.erc20ToNative(TokenAmount.parse("1", 6)!!)
        assertEquals(listOf(TxEffect.SendsUsdc(one, spender)), CallDecoder.decode(spender, one, ByteArray(0)))
    }

    @Test
    fun revoke() = assertEquals(
        listOf(TxEffect.RevokesAllowance(token, spender)),
        CallDecoder.decode(token, zero, Erc20.approve(spender, BigInteger.ZERO)),
    )

    @Test
    fun permit2ApproveIsAnAllowance() {
        val permit2 = app.gallium.wallet.core.chain.swap.SwapContracts.ARC.permit2
        val call = app.gallium.wallet.core.chain.swap.SwapCalls.permit2Approve(token, spender, BigInteger.valueOf(5_000_000), 1_800_000_000L)
        assertEquals(
            listOf(TxEffect.GrantsAllowance(token, spender, BigInteger.valueOf(5_000_000))),
            CallDecoder.decode(permit2, zero, call),
        )
    }

    @Test
    fun permit2ApproveOfZeroIsARevoke() {
        val permit2 = app.gallium.wallet.core.chain.swap.SwapContracts.ARC.permit2
        val call = app.gallium.wallet.core.chain.swap.SwapCalls.permit2Approve(token, spender, BigInteger.ZERO, 0L)
        assertEquals(listOf(TxEffect.RevokesAllowance(token, spender)), CallDecoder.decode(permit2, zero, call))
    }

    @Test
    fun unlimitedApproval() {
        val effect = CallDecoder.decode(token, zero, Erc20.approve(spender, Abi.MAX_UINT256)).single() as TxEffect.GrantsAllowance
        assertTrue(effect.unlimited)
        assertEquals(spender, effect.spender)
    }

    /** ethers: increaseAllowance(spender, 5), transferFrom(owner, spender, 7), setApprovalForAll(spender, true). */
    @Test
    fun otherKnownCalls() {
        assertEquals(
            listOf(TxEffect.GrantsAllowance(token, spender, BigInteger.valueOf(5))),
            CallDecoder.decode(token, zero, Hex.decode("0x3950935100000000000000000000000073742278c31a76dbb0d2587d03ef92e6e21410230000000000000000000000000000000000000000000000000000000000000005")),
        )
        assertEquals(
            listOf(TxEffect.MovesTokenFrom(token, owner, spender, BigInteger.valueOf(7))),
            CallDecoder.decode(token, zero, Hex.decode("0x23b872dd000000000000000000000000e8df59a37373608a64e77b94b1979dacb8ff8a3300000000000000000000000073742278c31a76dbb0d2587d03ef92e6e21410230000000000000000000000000000000000000000000000000000000000000007")),
        )
        assertEquals(
            listOf(TxEffect.GrantsAllItems(token, spender, approved = true)),
            CallDecoder.decode(token, zero, Hex.decode("0xa22cb46500000000000000000000000073742278c31a76dbb0d2587d03ef92e6e21410230000000000000000000000000000000000000000000000000000000000000001")),
        )
    }

    @Test
    fun erc20Transfer() = assertEquals(
        listOf(TxEffect.SendsToken(token, spender, BigInteger.valueOf(1_500_000))),
        CallDecoder.decode(token, zero, Erc20.transfer(spender, BigInteger.valueOf(1_500_000))),
    )

    @Test
    fun unknownAndTruncatedCalls() {
        assertEquals(
            listOf(TxEffect.CallsUnknownFunction(token, "0xdeadbeef")),
            CallDecoder.decode(token, zero, Hex.decode("0xdeadbeef")),
        )
        // approve with a missing argument can't be trusted: shown as unknown, not as a revoke.
        assertEquals(
            listOf(TxEffect.CallsUnknownFunction(token, Erc20.APPROVE)),
            CallDecoder.decode(token, zero, Erc20.approve(spender, BigInteger.ZERO).copyOf(36)),
        )
    }
}
