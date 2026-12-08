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
class RecoveryPhraseScreenshotTest {

    private fun screen(name: String, step: PhraseStep) = captureThemes("phrase_$name") {
        RecoveryPhraseScreen(step, onBack = {}, onShow = {}, onDone = {})
    }

    @Test
    fun warning() = screen("warning", PhraseStep.Warning)

    @Test
    fun words() = screen("words", PhraseStep.Words("test test test test test test test test test test test junk".split(" ")))
}
