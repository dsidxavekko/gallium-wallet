package app.gallium.wallet.feature.swap

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.swap.RateCheck
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapQuoter
import app.gallium.wallet.core.chain.swap.SwapStep as Plan
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class SwapScreenshotTest {

    private val usdcToken = app.gallium.wallet.core.chain.ArcNetwork.MAINNET.tokenOf(Asset.USDC)
    private val ecb = BigDecimal("1.1150")
    private val fee = TokenAmount(BigInteger.valueOf(4_000_000_000_000_000L), Usdc.NATIVE_DECIMALS)
    private val explorer = "https://explorer.arc.io/tx/0x34"

    private fun usdc(text: String) = requireNotNull(Asset.USDC.parse(text))

    private val fairQuote = SwapQuoter.of(Asset.USDC, usdc("100"), BigInteger.valueOf(89_650_000))
    private val approvals = listOf(
        Plan.ApprovePermit2(usdcToken, BigInteger.valueOf(100_000_000)),
        Plan.ApproveRouter(usdcToken, BigInteger.valueOf(100_000_000)),
        Plan.Swap,
    )

    @Test
    fun amount() = captureThemes("swap_amount") {
        AmountStep(
            step = SwapStep.Amount(text = "100", balances = mapOf(Asset.USDC to usdc("1284.5"), Asset.EURC to Asset.EURC.parse("20")!!)),
            onPay = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun amountNotEnoughForFees() = captureThemes("swap_amount_error") {
        AmountStep(
            step = SwapStep.Amount(
                pay = Asset.EURC,
                text = "5",
                balances = mapOf(Asset.USDC to Asset.USDC.zero(), Asset.EURC to Asset.EURC.parse("20")!!),
                error = SwapError.NoUsdcForFee,
            ),
            onPay = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun review() = captureThemes("swap_review") {
        ReviewStep(
            step = SwapStep.Review(SwapPlan(fairQuote, approvals, fee), RateCheck.Ok, ecb),
            networkName = "Arc Mainnet",
            isTestnet = false,
            biometrics = true,
            onSwap = {},
            onUsePin = {},
        )
    }

    @Test
    fun reviewBadRateOnTestnet() = captureThemes("swap_review_bad_rate") {
        val thin = SwapQuoter.of(Asset.USDC, usdc("1"), BigInteger.valueOf(100_000))
        ReviewStep(
            step = SwapStep.Review(
                SwapPlan(thin, listOf(Plan.Swap), fee),
                RateCheck.BadRate(poolRate = thin.rate, fairRate = BigDecimal.ONE.divide(ecb, java.math.MathContext.DECIMAL64)),
                ecb,
            ),
            networkName = "Arc Testnet",
            isTestnet = true,
            biometrics = true,
            onSwap = {},
            onUsePin = {},
        )
    }

    @Test
    fun reviewBigImpact() = captureThemes("swap_review_big_impact") {
        val big = SwapQuoter.of(Asset.USDC, usdc("100000"), BigInteger.valueOf(88_000_000_000))
        ReviewStep(
            step = SwapStep.Review(
                SwapPlan(big, listOf(Plan.Swap), fee),
                RateCheck.BigImpact(poolRate = big.rate, smallSwapRate = BigDecimal("0.8965")),
                ecb,
            ),
            networkName = "Arc Mainnet",
            isTestnet = false,
            biometrics = true,
            onSwap = {},
            onUsePin = {},
        )
    }

    @Test
    fun swapping() = captureThemes("swap_swapping") { SwappingStep(SwapStep.Swapping(step = 1, total = 3)) }

    @Test
    fun done() = captureThemes("swap_done") {
        DoneStep(SwapStep.Done(Asset.USDC, usdc("100"), Asset.EURC, fairQuote.amountOut, explorer, confirmed = true), onClose = {})
    }

    @Test
    fun failedAfterApprovals() = captureThemes("swap_failed") {
        FailedStep(SwapStep.Failed(SendFailure.NotSent, explorerUrl = null, approvalsDone = true), onClose = {})
    }
}
