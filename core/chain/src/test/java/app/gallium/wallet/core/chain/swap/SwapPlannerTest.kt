package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapPlannerTest {

    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val now = 1_800_000_000L
    private val permit2 = SwapContracts.ARC.permit2

    /** Answers `allowance` reads with what the test sets. */
    private class FakeRpc(
        val tokenAllowance: BigInteger,
        val permitAmount: BigInteger,
        val permitExpiration: Long,
        /** What Permit2's `allowance` answers instead of the usual triple, if set. */
        val permitReply: ByteArray? = null,
    ) : ChainRpc {
        override val network = ArcNetwork.MAINNET
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = when (Abi.selector(data)) {
            "0xdd62ed3e" -> Abi.word(tokenAllowance)
            "0x927da105" -> permitReply ?: Abi.word(permitAmount) + Abi.word(BigInteger.valueOf(permitExpiration)) + Abi.word(BigInteger.ZERO)
            else -> error("Unexpected call ${Hex.encode(data)}")
        }
        override suspend fun feeSuggestion() = FeeSuggestion(BigInteger.TEN.pow(10), BigInteger.TEN.pow(9))
        override suspend fun nativeBalance(address: EvmAddress) = TokenAmount.zero(18)
        override suspend fun gasPrice(): BigInteger = BigInteger.ZERO
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = BigInteger.ZERO
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.ZERO
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = null
    }

    private val units = BigInteger.valueOf(5_000_000)
    private val quote = SwapQuoter.of(Asset.USDC, Asset.USDC.parse("5")!!, BigInteger.valueOf(4_480_000))

    @Test fun `with no approvals both are needed before the swap`() = runTest {
        val plan = SwapPlanner(FakeRpc(BigInteger.ZERO, BigInteger.ZERO, 0)).plan(owner, quote, now)
        val usdc = ArcNetwork.MAINNET.tokenOf(Asset.USDC)
        assertEquals(listOf(SwapStep.ApprovePermit2(usdc, units), SwapStep.ApproveRouter(usdc, units), SwapStep.Swap), plan.steps)
    }

    @Test fun `approvals that are still good are not repeated`() = runTest {
        val plan = SwapPlanner(FakeRpc(units, units, now + 3_600)).plan(owner, quote, now)
        assertEquals(listOf<SwapStep>(SwapStep.Swap), plan.steps)
    }

    @Test fun `an allowance that is too small or about to expire is renewed`() = runTest {
        val tooSmall = SwapPlanner(FakeRpc(units, units - BigInteger.ONE, now + 3_600)).plan(owner, quote, now)
        assertTrue(tooSmall.steps.first() is SwapStep.ApproveRouter)
        val expiring = SwapPlanner(FakeRpc(units, units, now + 60)).plan(owner, quote, now)
        assertTrue(expiring.steps.first() is SwapStep.ApproveRouter)
        val tokenSmall = SwapPlanner(FakeRpc(units - BigInteger.ONE, units, now + 3_600)).plan(owner, quote, now)
        assertTrue(tokenSmall.steps.first() is SwapStep.ApprovePermit2)
    }

    @Test fun `the fee ceiling covers every step`() = runTest {
        val full = SwapPlanner(FakeRpc(BigInteger.ZERO, BigInteger.ZERO, 0)).plan(owner, quote, now)
        val swapOnly = SwapPlanner(FakeRpc(units, units, now + 3_600)).plan(owner, quote, now)
        // max fee per gas = 2 × 10 gwei + 1 gwei = 21 gwei.
        val gwei21 = BigInteger.valueOf(21).multiply(BigInteger.TEN.pow(9))
        assertEquals(SwapPlanner.SWAP_GAS.multiply(gwei21), swapOnly.feeCeiling.units)
        assertEquals((SwapPlanner.SWAP_GAS + SwapPlanner.APPROVE_GAS * BigInteger.TWO).multiply(gwei21), full.feeCeiling.units)
    }

    @Test fun `an allowance another app left on Permit2 is kept on top of the swap`() = runTest {
        val left = BigInteger.valueOf(1_000_000)
        val plan = SwapPlanner(FakeRpc(left, BigInteger.ZERO, 0)).plan(owner, quote, now)
        val usdc = ArcNetwork.MAINNET.tokenOf(Asset.USDC)
        // Never below what this swap needs, and the other app's 1 USDC is still there after the swap takes its 5.
        assertEquals(SwapStep.ApprovePermit2(usdc, left + units), plan.steps.first())
    }

    @Test fun `a short Permit2 answer is a network error, not a crash`() = runTest {
        for (reply in listOf(ByteArray(0), ByteArray(32), ByteArray(63))) {
            val planner = SwapPlanner(FakeRpc(units, units, now + 3_600, permitReply = reply))
            val error = runCatching { planner.plan(owner, quote, now) }.exceptionOrNull()
            assertTrue("${reply.size} bytes", error is ChainException)
        }
        // Two words are enough: the third (the nonce) isn't read.
        val twoWords = Abi.word(units) + Abi.word(BigInteger.valueOf(now + 3_600))
        assertEquals(listOf<SwapStep>(SwapStep.Swap), SwapPlanner(FakeRpc(units, units, now + 3_600, permitReply = twoWords)).plan(owner, quote, now).steps)
    }

    @Test fun `approvals are exact and short-lived, never unlimited`() = runTest {
        val planner = SwapPlanner(FakeRpc(BigInteger.ZERO, BigInteger.ZERO, 0))
        val usdc = ArcNetwork.MAINNET.tokenOf(Asset.USDC)
        val tokenApprove = planner.callFor(SwapStep.ApprovePermit2(usdc, units), quote, now)
        assertEquals(usdc, tokenApprove.to)
        assertEquals(units, Abi.uint(Abi.argument(tokenApprove.data, 1)))
        val permitApprove = planner.callFor(SwapStep.ApproveRouter(usdc, units), quote, now)
        assertEquals(permit2, permitApprove.to)
        assertEquals(units, Abi.uint(Abi.argument(permitApprove.data, 2)))
        assertEquals(BigInteger.valueOf(now + SwapPlanner.ALLOWANCE_LIFETIME_SECONDS), Abi.uint(Abi.argument(permitApprove.data, 3)))
        val swap = planner.callFor(SwapStep.Swap, quote, now)
        assertEquals(SwapContracts.ARC.router, swap.to)
    }
}
