package app.gallium.wallet.feature.home

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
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

    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")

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
    fun tutorialCard() = captureThemes("home_tutorial") {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$0.00", recent = emptyList(), showTutorial = true),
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
                recent = listOf(
                    Activity("0x01", 1_793_448_000L, Activity.Kind.Received(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger("50000000"), 6)), mom)),
                    Activity("0x02", 1_793_447_000L, Activity.Kind.Sent(Money(ArcNetwork.TESTNET.eurc, Asset.EURC, "EURC", TokenAmount(BigInteger("25000000"), 6)), mom)),
                ),
                names = mapOf(mom to "Mom"),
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
