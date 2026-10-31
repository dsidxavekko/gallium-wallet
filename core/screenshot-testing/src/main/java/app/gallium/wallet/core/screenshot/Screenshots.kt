package app.gallium.wallet.core.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.gallium.wallet.core.ui.theme.GalliumTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage

/** Phone-sized screen for all screenshots: a typical 1080×2400 device. */
const val PHONE = "w411dp-h914dp-xxhdpi"

/**
 * Captures [content] in the light and the dark theme as `<name>_light.png` and `<name>_dark.png`
 * under `src/test/screenshots` of the calling module.
 *
 * A small pixel tolerance absorbs font anti-aliasing differences between macOS (where reference
 * images are recorded) and the Linux CI runner.
 */
@OptIn(ExperimentalRoborazziApi::class)
fun captureThemes(name: String, content: @Composable () -> Unit) {
    val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.001f))
    for ((suffix, dark) in listOf("light" to false, "dark" to true)) {
        captureRoboImage("src/test/screenshots/${name}_$suffix.png", roborazziOptions = options) {
            GalliumTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) { content() }
            }
        }
    }
}
