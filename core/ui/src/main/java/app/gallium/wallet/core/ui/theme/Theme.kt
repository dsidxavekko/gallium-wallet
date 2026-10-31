package app.gallium.wallet.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.google.android.material.color.MaterialColors

/**
 * App-wide Material You theme. minSdk is 31, so dynamic (wallpaper) colors are always available
 * and no fallback palette is needed.
 *
 * [pureBlack] only matters in the dark theme: backgrounds become true black (AMOLED), cards keep their tint.
 */
@Composable
fun GalliumTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme, pureBlack) {
        val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (darkTheme && pureBlack) dynamic.pureBlack() else dynamic
    }
    val extraColors = remember(colorScheme, darkTheme) { extraColors(colorScheme, darkTheme) }

    CompositionLocalProvider(LocalGalliumColors provides extraColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = GalliumTypography,
            content = content,
        )
    }
}

/** Colors Material 3 has no role for. Read them as `GalliumTheme.colors.success`. */
@Immutable
data class GalliumColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
)

object GalliumTheme {
    val colors: GalliumColors
        @Composable @ReadOnlyComposable
        get() = LocalGalliumColors.current
}

private val LocalGalliumColors = staticCompositionLocalOf<GalliumColors> { error("GalliumTheme is not applied") }

/** A plain green, shifted towards the wallpaper's primary hue so it sits well with the dynamic palette. */
private const val SUCCESS_SEED = 0xFF2E7D32.toInt()

private fun extraColors(scheme: ColorScheme, dark: Boolean): GalliumColors {
    val green = MaterialColors.harmonize(SUCCESS_SEED, scheme.primary.toArgb())
    val roles = MaterialColors.getColorRoles(green, !dark)
    return GalliumColors(
        success = Color(roles.accent),
        onSuccess = Color(roles.onAccent),
        successContainer = Color(roles.accentContainer),
        onSuccessContainer = Color(roles.onAccentContainer),
    )
}

private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
)
