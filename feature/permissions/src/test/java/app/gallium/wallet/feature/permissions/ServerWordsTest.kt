package app.gallium.wallet.feature.permissions

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.TokenAllowance
import app.gallium.wallet.core.chain.TokenInfo
import app.gallium.wallet.core.chain.Usdc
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

    private val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val words = "The code of this app is not published."

    private fun show() {
        val allowance = TokenAllowance(Usdc.ERC20_ADDRESS, TokenInfo("USDC", 6), spender, "XyloRouter", Abi.MAX_UINT256, 1_793_448_000L, Asset.USDC)
        compose.setContent {
            GalliumTheme(darkTheme = false) {
                PermissionList(
                    PermissionsState.Loaded(listOf(allowance)),
                    onRemove = {},
                    appChecks = mapOf(spender to AppCheck.Done(AddressRisk(RiskLevel.Yellow, words))),
                )
            }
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
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.permissions_check_yellow_text)).assertExists()
    }
}
