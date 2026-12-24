package app.gallium.wallet.feature.onboarding

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.ui.pin.NumberPad
import org.junit.Assert.assertTrue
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
class KeypadLayoutTest {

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

    private fun rightToLeft(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { content() }
    }

    private fun left(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left

    @Test
    fun digitsKeepTheirOrderInRightToLeftLanguages() {
        rightToLeft { NumberPad(onKey = {}, onBackspace = {}) }
        assertTrue(left("1") < left("3"))
    }

    @Test
    fun thePhraseKeyboardKeepsItsOrderAndNamesItsIconKeys() {
        val step = OnboardingStep.Import(PhraseEntry.empty(), emptyList(), emptySet(), badChecksum = false)
        rightToLeft { ImportStep(step, ImportActions({}, {}, {}, {}, {}, {}, {}, {})) }
        assertTrue(left("q") < left("p"))
        compose.onNodeWithContentDescription("Delete digit").assertExists()
        compose.onNodeWithContentDescription("Next word").assertExists()
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun thePinPadCanBeReachedInLandscape() {
        compose.setContent { PinStep("Create a PIN", "Six digits", 0, null, onDigit = {}, onBackspace = {}) }
        compose.onNodeWithText("0").performScrollTo().assertIsDisplayed()
    }
}
