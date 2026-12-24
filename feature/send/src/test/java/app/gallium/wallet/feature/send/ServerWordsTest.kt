package app.gallium.wallet.feature.send

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.ui.theme.GalliumTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The server writes English only, so its sentence must not show up in the middle of a translated screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class ServerWordsTest {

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

    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val words = "This address has never been used."

    private fun show() = compose.setContent {
        GalliumTheme(darkTheme = false) {
            RecipientStep(
                step = SendStep.Recipient(to.checksummed, RecipientCheck.Ok),
                onChange = {},
                onScan = {},
                onContinue = {},
                serverCheck = ServerCheck.Done(to, AddressRisk(RiskLevel.Yellow, words)),
            )
        }
    }

    @Test
    fun anEnglishAppShowsTheServersWords() {
        show()
        compose.onNodeWithText(words).assertExists()
    }

    @Test
    fun aTranslatedAppShowsItsOwnSentenceInstead() {
        RuntimeEnvironment.setQualifiers("+uk")
        show()
        compose.onNodeWithText(words).assertDoesNotExist()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.send_check_yellow_text)).assertExists()
    }
}
