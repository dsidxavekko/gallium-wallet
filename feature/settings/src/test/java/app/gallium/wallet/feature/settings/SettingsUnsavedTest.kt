package app.gallium.wallet.feature.settings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.data.ThemeMode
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
class SettingsUnsavedTest {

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

    private val note = "Some changes couldn't be saved and will be lost when the app closes or locks."

    private fun show(unsaved: Boolean) = compose.setContent {
        SettingsScreen(themeMode = ThemeMode.SYSTEM, onThemeMode = {}, onBack = {}, onPermissions = {}, unsavedChanges = unsaved)
    }

    @Test
    fun aChangeThatCouldNotBeSavedIsSaid() {
        show(unsaved = true)
        compose.onNodeWithText(note).assertExists()
    }

    @Test
    fun nothingIsSaidOtherwise() {
        show(unsaved = false)
        compose.onNodeWithText(note).assertDoesNotExist()
    }
}
