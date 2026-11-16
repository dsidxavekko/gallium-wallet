package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.ThemeMode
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
class SettingsScreenshotTest {

    @Test
    fun settings() = captureThemes("settings") {
        SettingsScreen(themeMode = ThemeMode.BLACK, onThemeMode = {}, onBack = {}, onPermissions = {}, totalCurrency = Fiat.EUR, accentColor = AccentColor.BLUE)
    }

    @Test
    fun settingsOnMainnet() = captureThemes("settings_mainnet") {
        SettingsScreen(themeMode = ThemeMode.SYSTEM, onThemeMode = {}, onBack = {}, onPermissions = {}, network = ArcNetwork.MAINNET)
    }

    @Test
    fun settingsInSimpleMode() = captureThemes("settings_simple") {
        SettingsScreen(
            themeMode = ThemeMode.SYSTEM,
            onThemeMode = {},
            onBack = {},
            onPermissions = {},
            simpleMode = true,
            // The advanced links are passed on purpose: simple mode is what hides them.
            onScheduled = {},
            onGlossary = {},
        )
    }
}
