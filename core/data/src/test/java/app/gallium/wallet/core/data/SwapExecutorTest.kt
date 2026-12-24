package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapPlanner
import app.gallium.wallet.core.chain.swap.SwapQuoter
import app.gallium.wallet.core.chain.swap.SwapStep
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapExecutorTest {

    private val owner = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val phrase = SeedPhrase.parse("test test test test test test test test test test test junk")!!
    private val usdcToken = ArcNetwork.TESTNET.tokenOf(Asset.USDC)
    private val units = BigInteger.valueOf(5_000_000)
    private val quote = SwapQuoter.of(Asset.USDC, Asset.USDC.parse("5")!!, BigInteger.valueOf(4_480_000))
    private val plan = SwapPlan(
        quote,
        listOf(SwapStep.ApprovePermit2(usdcToken, units), SwapStep.ApproveRouter(usdcToken, units), SwapStep.Swap),
        TokenAmount(BigInteger.TEN.pow(18), 18),
    )

    /** The most one step costs with the fake node's prices: 100,000 gas plus headroom at 2 gwei (and 1 wei of tip). */
    private val stepFee = BigInteger.valueOf(120_000) * BigInteger.valueOf(2_000_000_001)

    private class Signer : TransactionSigner {
        var count = 0
        val nonces = ArrayList<BigInteger>()
        override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction {
            count++
            nonces += tx.nonce
            return SignedTransaction(byteArrayOf(0x02), "0x" + count.toString(16).padStart(64, '0'))
        }
    }

    /** [estimateFails]: the step numbers (0-based) whose gas estimate reverts; [receipt] answers every receipt query. */
    private class Rpc(
        val estimateFails: Set<Int> = emptySet(),
        val receipt: (String) -> ReceiptStatus? = { ReceiptStatus.Success },
        /** What the pool answers (6-decimal units) when the swap is priced again; null = the pool can't be reached. */
        val poolAnswer: BigInteger? = BigInteger.valueOf(4_480_000),
        val blockTime: Long? = null,
        /** A node that keeps reporting this nonce, as one lagging behind does. */
        val staleNonce: BigInteger? = null,
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        val sentTo = ArrayList<EvmAddress>()
        val swapData = ArrayList<ByteArray>()
        var quotes = 0
        private var estimates = 0
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger {
            val n = estimates++
            if (n in estimateFails) throw ChainException("execution reverted", rejectedByNode = true)
            sentTo += to
            if (to == app.gallium.wallet.core.chain.swap.SwapContracts.ARC.router) swapData += data
            return BigInteger.valueOf(100_000)
        }
        override suspend fun latestBlockTime(): Long? = blockTime
        override suspend fun nonce(address: EvmAddress): BigInteger = staleNonce ?: BigInteger.valueOf(sentTo.size.toLong())
        override suspend fun feeSuggestion() = FeeSuggestion(BigInteger.TEN.pow(9), BigInteger.ONE)
        override suspend fun sendRawTransaction(raw: ByteArray) = "0x" + "00".repeat(32)
        override suspend fun receiptStatus(hash: String) = receipt(hash)
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray {
            quotes++
            val out = poolAnswer ?: throw ChainException("no answer")
            return out.toByteArray().let { ByteArray(32 - it.size) + it } + ByteArray(32)
        }
    }

    private fun executor(rpc: Rpc, signer: Signer = Signer()) =
        SwapExecutor(TransactionPlanner(rpc), SwapPlanner(rpc), SwapQuoter(rpc), TransactionSender(signer, rpc, OwnTransactions { }), rpc) to signer

    @Test fun `all steps run in order and the swap goes to the router`() = runTest {
        val rpc = Rpc()
        val (executor, signer) = executor(rpc)
        val steps = ArrayList<Int>()
        val outcome = executor.execute(phrase, owner, plan, onStep = { steps += it }, nowSeconds = { 1_800_000_000L })
        assertTrue(outcome is SwapOutcome.Done)
        assertEquals(3, signer.count)
        assertEquals(listOf(0, 1, 2), steps)
        assertEquals(usdcToken, rpc.sentTo[0])
        assertEquals(app.gallium.wallet.core.chain.swap.SwapContracts.ARC.permit2, rpc.sentTo[1])
        assertEquals(app.gallium.wallet.core.chain.swap.SwapContracts.ARC.router, rpc.sentTo[2])
    }

    @Test fun `deadlines follow the chain's clock, not a phone clock that runs hours ahead`() = runTest {
        val chainNow = System.currentTimeMillis() / 1000 - 6 * 3600 // the phone is six hours ahead of the chain
        val rpc = Rpc(blockTime = chainNow)
        val (executor, _) = executor(rpc)
        assertTrue(executor.execute(phrase, owner, plan) is SwapOutcome.Done)
        // execute(bytes commands, bytes[] inputs, uint256 deadline): the third word after the selector.
        val data = rpc.swapData.single()
        val deadline = BigInteger(1, data.copyOfRange(4 + 64, 4 + 96)).toLong()
        assertTrue("deadline $deadline vs chain $chainNow", deadline in chainNow..(chainNow + 31 + 60))
    }

    @Test fun `a swap that can't be priced sends nothing and says the approvals are done`() = runTest {
        // Step 2 (the swap) reverts in the estimate, e.g. the price moved past the minimum.
        val (executor, signer) = executor(Rpc(estimateFails = (2..20).toSet()))
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L })
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 2, approvalsDone = true), outcome)
        assertEquals(2, signer.count)
    }

    @Test fun `a failing first step stops everything before any money moves`() = runTest {
        val (executor, signer) = executor(Rpc(estimateFails = setOf(0)))
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L })
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 0, approvalsDone = false), outcome)
        assertEquals(0, signer.count)
    }

    @Test fun `a reverted approval stops the swap`() = runTest {
        val (executor, signer) = executor(Rpc(receipt = { ReceiptStatus.Failed }))
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) as SwapOutcome.Failed
        assertEquals(SendFailure.Reverted, outcome.reason)
        assertEquals(0, outcome.step)
        assertEquals(1, signer.count)
    }

    @Test fun `an approval that never reaches a block stops the swap as unknown`() = runTest {
        val (executor, signer) = executor(Rpc(receipt = { null }))
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) as SwapOutcome.Failed
        assertEquals(SendFailure.Unknown, outcome.reason)
        assertEquals(1, signer.count)
    }

    @Test fun `with approvals already in place only the swap runs`() = runTest {
        val (executor, signer) = executor(Rpc())
        val swapOnly = plan.copy(steps = listOf(SwapStep.Swap))
        val outcome = executor.execute(phrase, owner, swapOnly, nowSeconds = { 1_800_000_000L })
        assertTrue(outcome is SwapOutcome.Done)
        assertEquals(1, signer.count)
    }

    private fun hexOf(units: Long) = units.toString(16).padStart(64, '0')

    private fun containsWord(data: ByteArray, word: String) = app.gallium.wallet.core.chain.Hex.encode(data).contains(word)

    @Test fun `the swap is priced again right before it is signed`() = runTest {
        val rpc = Rpc()
        val (executor, _) = executor(rpc)
        executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L })
        assertEquals(1, rpc.quotes)
    }

    @Test fun `a pool that now pays less than the shown minimum stops the swap before it is signed`() = runTest {
        // Shown minimum is 4_471_040 (0.2 % under 4_480_000); the pool now pays 4_400_000.
        val rpc = Rpc(poolAnswer = BigInteger.valueOf(4_400_000))
        val (executor, signer) = executor(rpc)
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L })
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 2, approvalsDone = true), outcome)
        assertEquals(2, signer.count)
    }

    @Test fun `a pool that can't be asked stops the swap before it is signed`() = runTest {
        val (executor, signer) = executor(Rpc(poolAnswer = null))
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L })
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 2, approvalsDone = true), outcome)
        assertEquals(2, signer.count)
    }

    @Test fun `a slightly worse price above the shown minimum keeps the shown minimum`() = runTest {
        val rpc = Rpc(poolAnswer = BigInteger.valueOf(4_475_000))
        val (executor, _) = executor(rpc)
        assertTrue(executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) is SwapOutcome.Done)
        assertTrue(containsWord(rpc.swapData.single(), hexOf(4_471_040)))
    }

    @Test fun `a better price raises the minimum with it`() = runTest {
        // 4_500_000 * 0.998 = 4_491_000.
        val rpc = Rpc(poolAnswer = BigInteger.valueOf(4_500_000))
        val (executor, _) = executor(rpc)
        assertTrue(executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) is SwapOutcome.Done)
        assertTrue(containsWord(rpc.swapData.single(), hexOf(4_491_000)))
    }

    @Test fun `no step is signed once the fees would pass the fee shown on review`() = runTest {
        val (executor, signer) = executor(Rpc())
        val shown = plan.copy(feeCeiling = TokenAmount(stepFee * BigInteger.valueOf(2), 18))
        val outcome = executor.execute(phrase, owner, shown, nowSeconds = { 1_800_000_000L })
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 2, approvalsDone = true), outcome)
        assertEquals(2, signer.count)
    }

    @Test fun `fees that add up to exactly the fee shown are fine`() = runTest {
        val (executor, _) = executor(Rpc())
        val shown = plan.copy(feeCeiling = TokenAmount(stepFee * BigInteger.valueOf(3), 18))
        assertTrue(executor.execute(phrase, owner, shown, nowSeconds = { 1_800_000_000L }) is SwapOutcome.Done)
    }

    @Test fun `a step a lagging node can't price yet is tried again`() = runTest {
        // The second estimate comes from a node that hasn't seen the first approval.
        val (executor, signer) = executor(Rpc(estimateFails = setOf(1)))
        assertTrue(executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) is SwapOutcome.Done)
        assertEquals(3, signer.count)
    }

    @Test fun `a nonce an earlier step spent is not used again`() = runTest {
        val (executor, signer) = executor(Rpc(staleNonce = BigInteger.valueOf(7)))
        assertTrue(executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) is SwapOutcome.Done)
        assertEquals(listOf(7L, 8L, 9L).map(BigInteger::valueOf), signer.nonces)
    }

    @Test fun `an approval that reverts after the first wait is reported as reverted`() = runTest {
        val rpc = Rpc(receipt = { if (testScheduler.currentTime < 5_200) null else ReceiptStatus.Failed })
        val (executor, signer) = executor(rpc)
        val outcome = executor.execute(phrase, owner, plan, nowSeconds = { 1_800_000_000L }) as SwapOutcome.Failed
        assertEquals(SendFailure.Reverted, outcome.reason)
        assertEquals(1, signer.count)
    }

    @Test fun `a node whose clock is far ahead gets nothing signed`() = runTest {
        val (executor, signer) = executor(Rpc(blockTime = System.currentTimeMillis() / 1000 + 24 * 3600))
        val outcome = executor.execute(phrase, owner, plan)
        assertEquals(SwapOutcome.Failed(SendFailure.NotSent, null, step = 0, approvalsDone = false), outcome)
        assertEquals(0, signer.count)
    }
}
