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
class NotesScreenshotTest {

    private fun content(state: NotesState) = captureThemes("notes_${state::class.simpleName!!.lowercase()}") {
        NotesContent(state, networkName = "Arc Testnet", onTurnOn = {}, onCheck = {}, onConfirm = {})
    }

    @Test fun off() = content(NotesState.Off())

    @Test fun on() = content(NotesState.On)

    @Test fun unavailable() = content(NotesState.Unavailable)
}
