package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What [SwapQuoter.quote] makes of the quoter's raw answer. */
class SwapQuoterTest {

    private class QuoterRpc(val reply: ByteArray) : ChainRpc {
        override val network = ArcNetwork.MAINNET
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = reply
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
    }

    private val oneDollar = Asset.USDC.parse("1")!!

    private suspend fun failsWith(reply: ByteArray): Boolean =
        runCatching { SwapQuoter(QuoterRpc(reply)).quote(Asset.USDC, oneDollar) }.exceptionOrNull() is ChainException

    @Test fun `a normal answer is read`() = runTest {
        val quote = SwapQuoter(QuoterRpc(Abi.word(BigInteger.valueOf(896_853)) + Abi.word(BigInteger.valueOf(90_000)))).quote(Asset.USDC, oneDollar)
        assertEquals(BigInteger.valueOf(896_853), quote.amountOut.units)
    }

    @Test fun `an answer shorter than the two words is refused`() = runTest {
        assertTrue(failsWith(ByteArray(0)))
        assertTrue(failsWith(Abi.word(BigInteger.valueOf(896_853))))
        assertTrue(failsWith(ByteArray(63)))
    }

    @Test fun `an absurd price is refused instead of shown`() = runTest {
        val max = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE
        assertTrue(failsWith(Abi.word(max) + Abi.word(BigInteger.ZERO)))
        // Exactly at the cap still reads; one unit above it doesn't.
        val cap = BigInteger.valueOf(1_000_000L * SwapQuoter.MAX_OUT_PER_IN)
        assertEquals(cap, SwapQuoter(QuoterRpc(Abi.word(cap) + Abi.word(BigInteger.ZERO))).quote(Asset.USDC, oneDollar).amountOut.units)
        assertTrue(failsWith(Abi.word(cap + BigInteger.ONE) + Abi.word(BigInteger.ZERO)))
    }

    @Test fun `buying USDC with a capped answer never overflows`() = runTest {
        // The largest EURC amount a person can type, at the cap: still fits once scaled to 18 decimals.
        val most = Asset.EURC.parse("999999999999.999999")!!
        val out = most.units.multiply(BigInteger.valueOf(SwapQuoter.MAX_OUT_PER_IN))
        val quote = SwapQuoter(QuoterRpc(Abi.word(out) + Abi.word(BigInteger.ZERO))).quote(Asset.EURC, most)
        assertEquals(18, quote.amountOut.decimals)
    }
}
