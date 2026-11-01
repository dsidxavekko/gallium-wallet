package app.gallium.wallet.core.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import app.gallium.wallet.core.ui.LocalClock
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations
import app.gallium.wallet.core.ui.theme.GalliumTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Phone-sized screen for all screenshots: a typical 1080×2400 device. */
const val PHONE = "w411dp-h914dp-xxhdpi"

/** A blue "wallpaper": screenshots show the app the way most phones will. */
const val SCREENSHOT_SEED = 0xFF3F6FB5.toInt()

/** "Now" in every screenshot: Oct 31, 2026, 14:00 UTC, so "Today" / "Yesterday" labels never drift. */
val SCREENSHOT_CLOCK: Clock = Clock.fixed(Instant.parse("2026-10-31T14:00:00Z"), ZoneOffset.UTC)

/**
 * Captures [content] in the light and the dark theme as `<name>_light.png` and `<name>_dark.png`
 * under `src/test/screenshots` of the calling module.
 *
 * Colors come from a fixed seed ([SCREENSHOT_SEED]): Robolectric has no wallpaper palette.
 * One-off entrance animations are off, so each image shows the settled screen.
 * A small pixel tolerance absorbs font anti-aliasing differences between macOS (where reference
 * images are recorded) and the Linux CI runner.
 */
@OptIn(ExperimentalRoborazziApi::class)
fun captureThemes(name: String, content: @Composable () -> Unit) {
    val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.001f))
    for ((suffix, dark) in listOf("light" to false, "dark" to true)) {
        captureRoboImage("src/test/screenshots/${name}_$suffix.png", roborazziOptions = options) {
            CompositionLocalProvider(LocalClock provides SCREENSHOT_CLOCK, LocalEntranceAnimations provides false) {
                GalliumTheme(darkTheme = dark, accentSeed = SCREENSHOT_SEED) {
                    Surface(Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }
}
