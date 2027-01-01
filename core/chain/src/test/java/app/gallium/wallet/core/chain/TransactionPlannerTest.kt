package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionPlannerTest {

    private val from = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private fun usdc(text: String) = Usdc.erc20ToNative(TokenAmount.parse(text, 6)!!)
    private val gwei = BigInteger.TEN.pow(9)

    private class FakeRpc(
        var gas: BigInteger = BigInteger.valueOf(21_000),
        var fees: FeeSuggestion = FeeSuggestion(BigInteger.valueOf(20).multiply(BigInteger.TEN.pow(9)), BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(9))),
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress) = TokenAmount.zero(18)
        override suspend fun gasPrice(): BigInteger = BigInteger.ZERO
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray) = gas
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?) = ByteArray(0)
        override suspend fun feeSuggestion() = fees
        override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.valueOf(4)
        override suspend fun sendRawTransaction(raw: ByteArray) = "0x" + "00".repeat(32)
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = null
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
    }

    @Test
    fun quoteForOneDollar() = runTest {
        val quote = TransactionPlanner(FakeRpc()).quote(from, to, usdc("1"))
        assertEquals(BigInteger.valueOf(21_000), quote.gasLimit)
        // Expected: 21000 × 25 gwei; max: 21000 × (2 × 20 + 5) gwei.
        assertEquals(BigInteger.valueOf(21_000).multiply(gwei).multiply(BigInteger.valueOf(25)), quote.expectedFee.units)
        assertEquals(BigInteger.valueOf(21_000).multiply(gwei).multiply(BigInteger.valueOf(45)), quote.maxFee.units)
        assertEquals("\u200E< $0.01", DollarFormat.fee(quote.expectedFee))

        val tx = quote.transaction()
        assertEquals(5_042_002L, tx.chainId)
        assertEquals(BigInteger.valueOf(4), tx.nonce)
        assertEquals(BigInteger.TEN.pow(18), tx.value)
        assertEquals(gwei.multiply(BigInteger.valueOf(45)), tx.maxFeePerGas)
        assertEquals(gwei.multiply(BigInteger.valueOf(5)), tx.maxPriorityFeePerGas)
    }

    @Test
    fun affordabilityIncludesTheMaximumFee() = runTest {
        val quote = TransactionPlanner(FakeRpc()).quote(from, to, usdc("1"))
        assertTrue(quote.isAffordable(quote.maxTotal))
        assertFalse(quote.isAffordable(TokenAmount(quote.maxTotal.units - BigInteger.ONE, 18)))
        assertFalse(quote.isAffordable(usdc("1")))
    }

    @Test
    fun maxSendableLeavesRoomForTheFee() = runTest {
        val transfers = TransactionPlanner(FakeRpc())
        val balance = usdc("10")
        val max = transfers.maxSendable(from, to, balance)
        val quote = transfers.quote(from, to, max)
        assertTrue(quote.isAffordable(balance))
        assertEquals(balance, quote.maxTotal)
    }

    @Test
    fun maxSendableIsZeroWhenTheFeeDoesntFit() = runTest {
        val max = TransactionPlanner(FakeRpc()).maxSendable(from, to, TokenAmount(BigInteger.ONE, 18))
        assertTrue(max.isZero)
    }

    @Test
    fun contractRecipientsGetGasHeadroom() {
        assertEquals(BigInteger.valueOf(21_000), TransactionPlanner.gasLimitFor(BigInteger.valueOf(21_000)))
        assertEquals(BigInteger.valueOf(36_000), TransactionPlanner.gasLimitFor(BigInteger.valueOf(30_000)))
    }

    @Test
    fun callDataGoesIntoTheTransaction() = runTest {
        val data = Erc20.approve(to, BigInteger.ZERO)
        val quote = TransactionPlanner(FakeRpc(gas = BigInteger.valueOf(30_000))).quote(from, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), data)
        assertEquals(BigInteger.valueOf(36_000), quote.gasLimit)
        assertEquals(Hex.encode(data), Hex.encode(quote.transaction().data))
        assertEquals(BigInteger.ZERO, quote.transaction().value)
    }

    @Test(expected = IllegalArgumentException::class)
    fun erc20UnitsAreRejected() {
        TransactionQuote(5_042_002, from, to, TokenAmount.parse("1", 6)!!, ByteArray(0), BigInteger.ZERO, BigInteger.ONE,
            FeeSuggestion(BigInteger.ONE, BigInteger.ONE))
    }

    @Test
    fun aTipAboveTheCeilingIsRefused() = runTest {
        val rpc = FakeRpc(fees = FeeSuggestion(BigInteger.valueOf(20) * gwei, Fees.MAX_PRICE_PER_GAS + BigInteger.ONE))
        assertRefused { TransactionPlanner(rpc).quote(from, to, usdc("1")) }
    }

    @Test
    fun aBaseFeeAboveTheCeilingIsRefused() = runTest {
        val rpc = FakeRpc(fees = FeeSuggestion(Fees.MAX_PRICE_PER_GAS + BigInteger.ONE, gwei))
        assertRefused { TransactionPlanner(rpc).quote(from, to, usdc("1")) }
    }

    @Test
    fun aHugeGasEstimateIsRefused() = runTest {
        val rpc = FakeRpc(gas = Fees.MAX_GAS_LIMIT)
        // 2M gas × 1.2 headroom is over the gas ceiling.
        assertRefused { TransactionPlanner(rpc).quote(from, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), Erc20.approve(to, BigInteger.ZERO)) }
    }

    @Test
    fun aFeeOverOneDollarIsRefusedEvenWhenEachPartIsWithinItsCeiling() = runTest {
        // Each part is allowed, but 1.5M gas at (2 × 400 + 400) gwei = 1.8 USDC.
        val rpc = FakeRpc(gas = BigInteger.valueOf(1_250_000), fees = FeeSuggestion(BigInteger.valueOf(400) * gwei, BigInteger.valueOf(400) * gwei))
        assertRefused { TransactionPlanner(rpc).quote(from, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), Erc20.approve(to, BigInteger.ZERO)) }
    }

    @Test
    fun theCeilingsAreInclusiveAndFarAboveNormalFees() = runTest {
        // Normal Arc fee: 20 + 5 gwei. The ceiling is 40 times the whole price.
        val atCeiling = FakeRpc(fees = FeeSuggestion(Fees.MAX_PRICE_PER_GAS, Fees.MAX_PRICE_PER_GAS))
        val quote = TransactionPlanner(atCeiling).quote(from, to, usdc("1"))
        // A plain transfer at the highest accepted prices still costs about 6 cents.
        assertTrue(quote.maxFee.units < BigInteger.TEN.pow(17))
        Fees.ensureReasonable(BigInteger.valueOf(21_000), FeeSuggestion(BigInteger.valueOf(20) * gwei, BigInteger.valueOf(5) * gwei))
    }

    private suspend fun assertRefused(block: suspend () -> Unit) {
        try {
            block()
            org.junit.Assert.fail("Expected the fee to be refused")
        } catch (_: ChainException) {
            // expected
        }
    }

    @Test
    fun aNoteGoesAfterTheTokenCallAndAloneForUsdc() = runTest {
        val note = byteArrayOf(0x47, 0x4e, 1, 9, 9)
        val eurc = TransactionPlanner(FakeRpc()).quoteTransfer(from, to, Asset.EURC, TokenAmount.parse("1", 6)!!, note)
        assertEquals(Erc20.transfer(to, java.math.BigInteger("1000000")).toList() + note.toList(), eurc.data.toList())
        val usdc = TransactionPlanner(FakeRpc()).quoteTransfer(from, to, Asset.USDC, usdc("1"), note)
        assertEquals(note.toList(), usdc.data.toList())
        assertEquals(0, TransactionPlanner(FakeRpc()).quoteTransfer(from, to, Asset.USDC, usdc("1")).data.size)
    }
}
