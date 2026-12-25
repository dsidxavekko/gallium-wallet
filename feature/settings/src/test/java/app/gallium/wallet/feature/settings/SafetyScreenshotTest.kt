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
class SafetyScreenshotTest {
    @Test fun mixed() = captureThemes("safety_mixed") {
        SafetyScreen(
            listOf(
                SafetyItem.PhraseCheck to SafetyStatus.Good, SafetyItem.ScreenLock to SafetyStatus.Good, SafetyItem.Permissions to SafetyStatus.Attention,
                SafetyItem.DriveCopy to SafetyStatus.Attention, SafetyItem.Fingerprint to SafetyStatus.Good, SafetyItem.Alerts to SafetyStatus.Unknown,
            ),
            onBack = {}, onItem = {},
        )
    }
}
