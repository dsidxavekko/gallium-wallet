package app.gallium.wallet.feature.access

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
class AccessScreenshotTest {

    @Test
    fun accessAllOn() = captureThemes("access") {
        AccessContent(statusOf = { AccessStatus.of(it, granted = true) }, onBack = {}, onOpenSystemSettings = {})
    }

    @Test
    fun accessCameraAndNotificationsOff() = captureThemes("access_off") {
        AccessContent(statusOf = { AccessStatus.of(it, granted = false) }, onBack = {}, onOpenSystemSettings = {})
    }
}
