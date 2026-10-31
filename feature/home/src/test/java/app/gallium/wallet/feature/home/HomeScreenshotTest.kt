package app.gallium.wallet.feature.home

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

    private fun home(state: HomeUiState) = captureThemes("home_${state.name}") {
        HomeScreen(state = state, onRefresh = {}, onSend = {}, onReceive = {}, onSettings = {})
    }

    private val HomeUiState.name get() = when {
        error -> "error"
        balanceText == null -> "loading"
        else -> "balance"
    }

    @Test fun balance() = home(HomeUiState(networkName = "Arc Testnet", balanceText = "$1,284.50"))

    @Test fun loading() = home(HomeUiState(networkName = "Arc Testnet", balanceText = null))

    @Test fun networkError() = home(HomeUiState(networkName = "Arc Testnet", balanceText = "$1,284.50", error = true))
}
