package app.gallium.wallet.feature.tokens

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenFinding
import app.gallium.wallet.core.chain.TokenReport
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class TokenCheckScreenshotTest {

    private val fake = EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2")

    @Test
    fun danger() = captureThemes("token_check_danger") {
        TokenCheckScreen(
            TokenCheckState.Done(
                TokenReport(
                    fake, null, "USD Coin", "USDC", TokenReport.Verdict.Danger,
                    listOf(TokenFinding.ImitatesCircle, TokenFinding.CanMint, TokenFinding.HasOwner, TokenFinding.SourceNotPublished),
                ),
            ),
            onBack = {},
        )
    }

    @Test
    fun official() = captureThemes("token_check_official") {
        TokenCheckScreen(
            TokenCheckState.Done(
                TokenReport(
                    EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"), Asset.EURC, "EURC", "EURC", TokenReport.Verdict.Official,
                    listOf(TokenFinding.CanMint, TokenFinding.CanBlockAddresses, TokenFinding.CanPause, TokenFinding.Upgradeable, TokenFinding.HasOwner),
                ),
            ),
            onBack = {},
        )
    }

    @Test
    fun noRedFlags() = captureThemes("token_check_no_red_flags") {
        TokenCheckScreen(
            TokenCheckState.Done(TokenReport(fake, null, "Moon Token", "MOON", TokenReport.Verdict.NoRedFlags, emptyList())),
            onBack = {},
            hidden = false,
        )
    }

    @Test
    fun entryWithTypo() = captureThemes("token_check_entry") {
        TokenCheckScreen(TokenCheckState.Entry("0x4f3b8005d6b3F4994a791D971bcD153E114D20c2", EntryProblem.BadChecksum), onBack = {})
    }
}
