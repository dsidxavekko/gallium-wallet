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
class FeedbackScreenshotTest {

    private fun content(name: String, state: FeedbackState) = captureThemes("feedback_$name") {
        FeedbackContent(state, onTextChange = {}, onSend = {}, onDone = {})
    }

    @Test fun empty() = content("empty", FeedbackState())

    @Test fun phraseWarning() = content(
        "phrase_warning",
        FeedbackState(text = "legal winner thank year wave sausage worth useful legal winner thank yellow", looksSecret = true),
    )

    @Test fun sent() = content("sent", FeedbackState(text = "Thanks", step = FeedbackStep.Sent))
}
