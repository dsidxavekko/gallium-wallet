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
class SecurityScreenshotTest {

    private fun screen(step: SecurityStep) = captureThemes("security_${step::class.simpleName!!.lowercase()}") {
        SecurityScreen(step, onBack = {}, onChangePin = {}, onBiometricsSwitch = {}, onDigit = {}, onBackspace = {})
    }

    @Test
    fun overview() = screen(SecurityStep.Overview(biometricsOn = true, biometricsAvailable = true, notice = SecurityNotice.PinChanged))

    @Test
    fun newPin() = screen(SecurityStep.NewPin(entered = 2, weak = true))
}
