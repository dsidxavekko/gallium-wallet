package app.gallium.wallet.feature.receive

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gallium.wallet.core.nfc.NfcPayload
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NfcTagEffectTest {

    @get:Rule(order = 0)
    val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @After fun tearDown() = NfcPayload.withdraw()

    private fun moveTo(state: Lifecycle.State) {
        compose.runOnUiThread { owner.registry.currentState = state }
        compose.waitForIdle()
    }

    @Test
    fun theTagIsTakenBackWhenTheAppIsLeftAndOfferedAgainOnReturn() {
        val link = "ethereum:0x70997970C51812dc3A010C7d01b50e0d17dc79C8@5042002"
        moveTo(Lifecycle.State.RESUMED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { NfcTagEffect(link, current = { link }) }
        }
        compose.waitForIdle()
        assertNotNull(NfcPayload.current())

        moveTo(Lifecycle.State.CREATED)
        assertNull(NfcPayload.current())

        moveTo(Lifecycle.State.RESUMED)
        assertNotNull(NfcPayload.current())
    }
}
