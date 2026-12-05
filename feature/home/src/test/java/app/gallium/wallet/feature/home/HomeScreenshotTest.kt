package app.gallium.wallet.feature.home

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.PublisherMessage
import app.gallium.wallet.core.crypto.EvmAddress
import java.util.TimeZone
import org.junit.Before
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
class HomeScreenshotTest {


    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun home(state: HomeUiState) = captureThemes("home_${state.name}") {
        HomeScreen(state = state, onRefresh = {}, onSend = {}, onReceive = {}, onSettings = {})
    }

    private val HomeUiState.name get() = when {
        error -> "error"
        balanceText == null -> "loading"
        else -> "balance"
    }

    @Test fun balance() = home(HomeUiState(networkName = "Arc Testnet", balanceText = "$1,284.50"))

    @Test
    fun withSwapButton() = captureThemes("home_swap") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Mainnet", balanceText = "$1,284.50", swapAvailable = true),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun withNationalCurrency() = captureThemes("home_national_currency") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Mainnet", balanceText = "$1,284.50", secondaryText = "≈ ₴58,251.34"),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun simpleMode() = captureThemes("home_simple") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$1,284.50", simple = true, hint = HomeAction.RECEIVE),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun tutorialCard() = captureThemes("home_tutorial") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$0.00", showTutorial = true),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun backupCard() = captureThemes("home_backup") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$12.00", showBackupCheck = true, offerCloudBackup = true),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun notesCard() = captureThemes("home_notes") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$12.00", offerNotes = true),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun updateCard() = captureThemes("home_update") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Mainnet", balanceText = "$12.00", newVersion = "0.9.2"),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun publisherMessage() = captureThemes("home_message") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Mainnet",
                balanceText = "$12.00",
                message = PublisherMessage("Arc Mainnet is upgrading tonight at 22:00 UTC. Transfers may take a few minutes.", warning = false),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    /** A warning from the publisher, together with a new version, in Simple mode. */
    @Test
    fun publisherWarningAndUpdate() = captureThemes("home_message_warning") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Mainnet",
                balanceText = "$12.00",
                simple = true,
                newVersion = "0.9.2",
                message = PublisherMessage("Version 0.9.0 has a bug in Send. Please update now.", warning = true),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun withOtherTokens() = captureThemes("home_other_tokens") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Testnet",
                balanceText = "$3.00",
                assets = listOf(AssetLine(Asset.USDC, "$3.00")),
                otherTokens = listOf(OtherTokenLine(EvmAddress("0x6b64b4BE058d33Fc37f45a92Ff7A45DA41DbF12b"), "Moon Token", "MOON", "10.00 MOON")),
                hiddenTokens = listOf(
                    OtherTokenLine(EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2"), "USD Coin", "USDC", "5.00 USDC"),
                    OtherTokenLine(EvmAddress("0xC5124C846c6e6307986988dFb7e743327aA05F19"), "Claim at x.xyz", "CLAIM", "< 0.0001 CLAIM"),
                ),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test
    fun withEuros() = captureThemes("home_assets") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Testnet",
                balanceText = "$1,563.80",
                leftOut = setOf(Asset.USYC),
                assets = listOf(
                    AssetLine(Asset.USDC, "$1,284.50"),
                    AssetLine(Asset.EURC, "€250.00", "≈ $279.30"),
                    AssetLine(Asset.USYC, "12.50 USYC"),
                ),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    /** A long converted total shrinks to fit one line instead of wrapping. */
    @Test
    fun bigTotal() = captureThemes("home_big_total") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Testnet",
                balanceText = "$12,345,678.90",
                assets = listOf(AssetLine(Asset.USDC, "$12,000,000.00"), AssetLine(Asset.EURC, "€309,560.00", "≈ $345,678.90")),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    /** Total shown in euros (Settings → Total balance in): the dollar row shows its euro value. */
    @Test
    fun totalInEuros() = captureThemes("home_total_euros") {
        HomeScreen(
            state = HomeUiState(
                networkName = "Arc Testnet",
                balanceText = "€1,399.74",
                assets = listOf(AssetLine(Asset.USDC, "$1,284.50", "≈ €1,149.74"), AssetLine(Asset.EURC, "€250.00")),
            ),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }

    @Test fun loading() = home(HomeUiState(networkName = "Arc Testnet", balanceText = null))

    @Test fun networkError() = home(HomeUiState(networkName = "Arc Testnet", balanceText = "$1,284.50", error = true))
}
