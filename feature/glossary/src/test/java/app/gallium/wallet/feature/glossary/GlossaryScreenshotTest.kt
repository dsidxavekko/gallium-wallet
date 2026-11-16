package app.gallium.wallet.feature.glossary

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
class GlossaryScreenshotTest {

    @Test
    fun glossary() = captureThemes("glossary") { GlossaryScreen(onBack = {}) }

    @Test
    fun glossaryWithATermOpen() = captureThemes("glossary_open") { GlossaryScreen(onBack = {}, open = GlossaryTerm.USDC) }
}
