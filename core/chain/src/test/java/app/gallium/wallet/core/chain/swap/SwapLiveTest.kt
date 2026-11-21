package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ArcRpc
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.JsonRpcClient
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigDecimal
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Reads the real Uniswap v4 pool on both Arc networks (nothing is sent). Off by default; run with -ParcLive. */
class SwapLiveTest {

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("arc.live") == "true")

    private fun rpc(network: ArcNetwork) = ArcRpc(network, JsonRpcClient(OkHttpClient(), network.rpcUrl))

    // Live ECB rate, with a recent fallback so the live test tracks real forex moves.
    private suspend fun liveEcb(): BigDecimal = runCatching {
        app.gallium.wallet.core.chain.FrankfurterApi(OkHttpClient()).eurToUsd().rate
    }.getOrDefault(BigDecimal("1.099"))

    @Test
    fun mainnetPoolPaysAFairPrice() = runTest {
        val ecb = liveEcb()
        val quote = SwapQuoter(rpc(ArcNetwork.MAINNET)).quote(Asset.USDC, requireNotNull(Asset.USDC.parse("100")))
        println("Live mainnet: 100 USDC -> ${quote.amountOut.toBigDecimal()} EURC (rate ${quote.rate}, ecb $ecb)")
        assertTrue(quote.rate > BigDecimal("0.85") && quote.rate < BigDecimal("0.95"))
        assertEquals(RateCheck.Ok, RateGuard.check(quote, ecb))
    }

    @Test
    fun mainnetQuoteBackToUsdc() = runTest {
        val ecb = liveEcb()
        val quote = SwapQuoter(rpc(ArcNetwork.MAINNET)).quote(Asset.EURC, requireNotNull(Asset.EURC.parse("100")))
        println("Live mainnet: 100 EURC -> ${quote.amountOut.toBigDecimal()} USDC (rate ${quote.rate}, ecb $ecb)")
        assertEquals(RateCheck.Ok, RateGuard.check(quote, ecb))
    }

    @Test
    fun testnetPoolIsReadable() = runTest {
        val ecb = liveEcb()
        val quote = SwapQuoter(rpc(ArcNetwork.TESTNET)).quote(Asset.USDC, requireNotNull(Asset.USDC.parse("1")))
        println("Live testnet: 1 USDC -> ${quote.amountOut.toBigDecimal()} EURC (guard: ${RateGuard.check(quote, ecb)})")
        assertTrue(quote.amountOut.units.signum() > 0)
    }

    @Test
    fun aFreshWalletNeedsAllThreeSteps() = runTest {
        val rpc = rpc(ArcNetwork.MAINNET)
        val quote = SwapQuoter(rpc).quote(Asset.USDC, requireNotNull(Asset.USDC.parse("1")))
        val plan = SwapPlanner(rpc).plan(EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8"), quote, System.currentTimeMillis() / 1000)
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps.last() == SwapStep.Swap)
    }
}
