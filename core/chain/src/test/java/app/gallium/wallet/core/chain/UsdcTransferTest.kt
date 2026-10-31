package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsdcTransferTest {

    private val from = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private fun usdc(text: String) = Usdc.erc20ToNative(TokenAmount.parse(text, 6)!!)
    private val gwei = BigInteger.TEN.pow(9)

    private class FakeRpc(var gas: BigInteger = BigInteger.valueOf(21_000)) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress) = TokenAmount.zero(18)
        override suspend fun gasPrice(): BigInteger = BigInteger.ZERO
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray) = gas
        override suspend fun feeSuggestion() =
            FeeSuggestion(BigInteger.valueOf(20).multiply(BigInteger.TEN.pow(9)), BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(9)))
        override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.valueOf(4)
        override suspend fun sendRawTransaction(raw: ByteArray) = "0x" + "00".repeat(32)
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = null
    }

    @Test
    fun quoteForOneDollar() = runTest {
        val quote = UsdcTransfers(FakeRpc()).quote(from, to, usdc("1"))
        assertEquals(BigInteger.valueOf(21_000), quote.gasLimit)
        // Expected: 21000 × 25 gwei; max: 21000 × (2 × 20 + 5) gwei.
        assertEquals(BigInteger.valueOf(21_000).multiply(gwei).multiply(BigInteger.valueOf(25)), quote.expectedFee.units)
        assertEquals(BigInteger.valueOf(21_000).multiply(gwei).multiply(BigInteger.valueOf(45)), quote.maxFee.units)
        assertEquals("< $0.01", DollarFormat.fee(quote.expectedFee))

        val tx = quote.transaction()
        assertEquals(5_042_002L, tx.chainId)
        assertEquals(BigInteger.valueOf(4), tx.nonce)
        assertEquals(BigInteger.TEN.pow(18), tx.value)
        assertEquals(gwei.multiply(BigInteger.valueOf(45)), tx.maxFeePerGas)
        assertEquals(gwei.multiply(BigInteger.valueOf(5)), tx.maxPriorityFeePerGas)
    }

    @Test
    fun affordabilityIncludesTheMaximumFee() = runTest {
        val quote = UsdcTransfers(FakeRpc()).quote(from, to, usdc("1"))
        assertTrue(quote.isAffordable(quote.maxTotal))
        assertFalse(quote.isAffordable(TokenAmount(quote.maxTotal.units - BigInteger.ONE, 18)))
        assertFalse(quote.isAffordable(usdc("1")))
    }

    @Test
    fun maxSendableLeavesRoomForTheFee() = runTest {
        val transfers = UsdcTransfers(FakeRpc())
        val balance = usdc("10")
        val max = transfers.maxSendable(from, to, balance)
        val quote = transfers.quote(from, to, max)
        assertTrue(quote.isAffordable(balance))
        assertEquals(balance, quote.maxTotal)
    }

    @Test
    fun maxSendableIsZeroWhenTheFeeDoesntFit() = runTest {
        val max = UsdcTransfers(FakeRpc()).maxSendable(from, to, TokenAmount(BigInteger.ONE, 18))
        assertTrue(max.isZero)
    }

    @Test
    fun contractRecipientsGetGasHeadroom() {
        assertEquals(BigInteger.valueOf(21_000), UsdcTransfers.gasLimitFor(BigInteger.valueOf(21_000)))
        assertEquals(BigInteger.valueOf(36_000), UsdcTransfers.gasLimitFor(BigInteger.valueOf(30_000)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun erc20UnitsAreRejected() {
        UsdcTransferQuote(5_042_002, from, to, TokenAmount.parse("1", 6)!!, BigInteger.ZERO, BigInteger.ONE,
            FeeSuggestion(BigInteger.ONE, BigInteger.ONE))
    }
}
