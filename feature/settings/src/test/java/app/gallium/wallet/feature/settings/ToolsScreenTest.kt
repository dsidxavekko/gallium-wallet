package app.gallium.wallet.feature.settings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.gallium.wallet.core.screenshot.PHONE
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
class ToolsScreenTest {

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

    private fun show(hasScheduled: Boolean) = compose.setContent {
        ToolsScreen(simpleMode = true, onCheckToken = {}, onTutorial = null, onScheduled = {}, onGlossary = {}, hasScheduled = hasScheduled)
    }

    @Test
    fun simpleModeKeepsScheduledTransfersWhileSomeAreWaiting() {
        show(hasScheduled = true)
        compose.onNodeWithText("Scheduled transfers").assertExists()
    }

    @Test
    fun simpleModeHidesAnEmptyScheduledTransfers() {
        show(hasScheduled = false)
        compose.onNodeWithText("Scheduled transfers").assertDoesNotExist()
    }
}
