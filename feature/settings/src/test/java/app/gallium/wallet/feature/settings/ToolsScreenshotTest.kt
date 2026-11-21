package app.gallium.wallet.feature.settings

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
class ToolsScreenshotTest {

    @Test
    fun tools() = captureThemes("tools") {
        ToolsScreen(simpleMode = false, onCheckToken = {}, onTutorial = {}, onScheduled = {}, onGlossary = {})
    }

    @Test
    fun toolsInSimpleModeOnMainnet() = captureThemes("tools_simple") {
        ToolsScreen(simpleMode = true, onCheckToken = {}, onTutorial = null, onScheduled = {}, onGlossary = {})
    }
}
