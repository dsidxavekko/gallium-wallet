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
class DecoyScreenshotTest {

    private fun screen(name: String, step: DecoyStep) = captureThemes("decoy_$name") {
        DecoyScreen(step, onBack = {}, actions = DecoyActions())
    }

    @Test
    fun overviewWithoutDecoy() = screen("overview_none", DecoyStep.Overview())

    @Test
    fun overviewWithDecoy() = screen("overview_set", DecoyStep.Overview(address = DECOY_ADDRESS, notice = DecoyNotice.PinChanged))

    @Test
    fun intro() = screen("intro", DecoyStep.Intro)

    @Test
    fun newPin() = screen("new_pin", DecoyStep.NewPin(entered = 0, taken = true))

    @Test
    fun phrase() = screen("phrase", DecoyStep.ShowPhrase(List(11) { "test" } + "junk"))

    @Test
    fun done() = screen("done", DecoyStep.Done(DECOY_ADDRESS))

    @Test
    fun removeDialog() = screen("remove", DecoyStep.Overview(address = DECOY_ADDRESS, confirmRemove = true))

    @Test
    fun securityOverviewWithDecoy() = captureThemes("security_overview_decoy") {
        SecurityScreen(
            SecurityStep.Overview(biometricsOn = false, biometricsAvailable = true, decoyEntry = true, decoyExists = true),
            onBack = {},
            onChangePin = {},
            onBiometricsSwitch = {},
            onDigit = {},
            onBackspace = {},
        )
    }
}
