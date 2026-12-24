package app.gallium.wallet.feature.settings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import app.gallium.wallet.core.screenshot.PHONE
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SettingsRecreationTest {

    // The Compose rule starts a plain activity, which a library module's test manifest does not declare.
    @get:Rule(order = 0)
    val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    /** Records the permission request instead of showing the system's dialog. */
    private class Requests : ActivityResultRegistry(), ActivityResultRegistryOwner {
        var code = 0
        override val activityResultRegistry: ActivityResultRegistry get() = this
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            code = requestCode
        }
    }

    @Test
    fun theSwitchThatAskedIsTurnedOnAlsoAfterTheScreenIsRecreated() {
        val requests = Requests()
        val changes = mutableListOf<Pair<AlertSwitch, Boolean>>()
        lateinit var switches: (AlertSwitch) -> (Boolean) -> Unit
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides requests) {
                switches = rememberAlertSwitches(setAlert = { which, on -> changes += which to on }, onBlocked = {})
            }
        }
        compose.runOnIdle { switches(AlertSwitch.Suspicious)(true) }

        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { requests.dispatchResult(requests.code, true) }

        compose.runOnIdle { assertEquals(listOf(AlertSwitch.Suspicious to true), changes) }
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun theNewPinPadCanBeReachedInLandscape() {
        compose.setContent { NewPinPad("New PIN", null, 0, onDigit = {}, onBackspace = {}) }
        compose.onNodeWithText("0").performScrollTo().assertIsDisplayed()
    }
}
