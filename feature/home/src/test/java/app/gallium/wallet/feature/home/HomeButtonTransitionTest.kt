package app.gallium.wallet.feature.home

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.SCREENSHOT_SEED
import app.gallium.wallet.core.ui.motion.LocalNavAnimatedScope
import app.gallium.wallet.core.ui.motion.LocalSharedTransitionScope
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.SharedKeys
import app.gallium.wallet.core.ui.motion.sharedContainerScreen
import app.gallium.wallet.core.ui.motion.sharedAxisX
import app.gallium.wallet.core.ui.theme.GalliumTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Send button growing into its screen, frame by frame, set up the way the nav host of the app does it. */
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class HomeButtonTransitionTest {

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

    private var sending by mutableStateOf(false)

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            GalliumTheme(darkTheme = false, accentSeed = SCREENSHOT_SEED) {
                SharedTransitionLayout(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        AnimatedContent(
                            sending,
                            transitionSpec = {
                                if (targetState) fadeIn(tween(Motion.MEDIUM)) togetherWith fadeOut(tween(Motion.MEDIUM)) else sharedAxisX(forward = false, SLIDE_PX)
                            },
                            label = "nav",
                        ) { open ->
                            CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                                if (open) {
                                    val container = Modifier.sharedContainerScreen(SharedKeys.SEND)
                                    Box(Modifier.fillMaxSize().then(container).background(MaterialTheme.colorScheme.background)) { Text("Recipient") }
                                } else {
                                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                        HomeScreen(HomeUiState(networkName = "Arc", balanceText = "$5.00"), {}, {}, {}, {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
    }

    private fun go(open: Boolean) {
        compose.runOnIdle { sending = open }
        compose.waitForIdle()
    }

    private fun bounds(button: Boolean): Rect? =
        compose.onAllNodes(if (button) hasText("Send") and hasClickAction() else hasText("Send"), useUnmergedTree = !button)
            .fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private fun eachFrame(check: (Int) -> Unit) {
        repeat(FRAMES) { frame ->
            compose.mainClock.advanceTimeBy(32)
            check(frame)
        }
    }

    @Test
    fun onlyTheBackgroundGrowsNotTheLabel() {
        start()
        val label = bounds(button = false)!!
        val button = bounds(button = true)!!
        var widest = button.width
        go(open = true)
        eachFrame { frame ->
            bounds(button = false)?.let { assertEquals("label width at frame $frame", label.width, it.width, 2f) }
            bounds(button = true)?.let { widest = maxOf(widest, it.width) }
        }
        assertTrue("the background grows: $widest", widest > button.width * 2)
    }

    @Test
    fun goingBackLeavesTheButtonItsSize() {
        start()
        val button = bounds(button = true)!!
        go(open = true)
        compose.mainClock.advanceTimeBy(2_000)
        assertNull("the button is gone under the open screen", bounds(button = true))
        go(open = false)
        eachFrame { frame ->
            bounds(button = true)?.let { assertEquals("button width at frame $frame", button.width, it.width, 1f) }
        }
        assertEquals(button, bounds(button = true))
    }

    private companion object {
        const val FRAMES = 20

        /** Less than the margin of the button: the window would cut its bounds. */
        const val SLIDE_PX = 20
    }
}
