package app.gallium.wallet.core.ui.theme

import android.annotation.SuppressLint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import app.gallium.wallet.core.ui.motion.Motion
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.DynamicColor
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeTonalSpot

/**
 * App-wide Material You theme. minSdk is 31, so dynamic (wallpaper) colors are always available
 * and no fallback palette is needed. [accentSeed] (an ARGB color) replaces the wallpaper with a palette
 * built from that color instead — the person's choice in Settings, and the fixed colors of screenshot tests
 * (Robolectric has no real wallpaper palette).
 *
 * [pureBlack] only matters in the dark theme: backgrounds become true black (AMOLED), cards keep their tint.
 */
@Composable
fun GalliumTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = false,
    accentSeed: Int? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme, pureBlack, accentSeed) {
        val base = when {
            accentSeed != null -> seededColorScheme(accentSeed, darkTheme)
            darkTheme -> dynamicDarkColorScheme(context)
            else -> dynamicLightColorScheme(context)
        }
        if (darkTheme && pureBlack) base.pureBlack() else base
    }
    // A new theme or accent flows into place instead of snapping (the first frame is never animated).
    val animated = colorScheme.animated()
    val extraColors = remember(colorScheme, darkTheme) { extraColors(colorScheme, darkTheme) }.animated()

    CompositionLocalProvider(LocalGalliumColors provides extraColors) {
        MaterialTheme(
            colorScheme = animated,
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
    /** Amber for "be careful" (caution findings, limited permissions): M3 has no role for it either. */
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

object GalliumTheme {
    val colors: GalliumColors
        @Composable @ReadOnlyComposable
        get() = LocalGalliumColors.current
}

private val LocalGalliumColors = staticCompositionLocalOf<GalliumColors> { error("GalliumTheme is not applied") }

/** A plain green, shifted towards the wallpaper's primary hue so it sits well with the dynamic palette. */
private const val SUCCESS_SEED = 0xFF2E7D32.toInt()

/** A plain amber, harmonized the same way. */
private const val WARNING_SEED = 0xFFB26A00.toInt()

private fun extraColors(scheme: ColorScheme, dark: Boolean): GalliumColors {
    val primary = scheme.primary.toArgb()
    val success = MaterialColors.getColorRoles(MaterialColors.harmonize(SUCCESS_SEED, primary), !dark)
    val warning = MaterialColors.getColorRoles(MaterialColors.harmonize(WARNING_SEED, primary), !dark)
    return GalliumColors(
        success = Color(success.accent),
        onSuccess = Color(success.onAccent),
        successContainer = Color(success.accentContainer),
        onSuccessContainer = Color(success.onAccentContainer),
        warning = Color(warning.accent),
        onWarning = Color(warning.onAccent),
        warningContainer = Color(warning.accentContainer),
        onWarningContainer = Color(warning.onAccentContainer),
    )
}

private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
)

/**
 * The scheme Android builds from a wallpaper (Tonal Spot), from one [seed] color instead.
 * Uses the Material library's color utilities — the same code the system uses for Material You.
 */
@SuppressLint("RestrictedApi")
fun seededColorScheme(seed: Int, dark: Boolean): ColorScheme {
    val scheme = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0)
    val roles = MaterialDynamicColors()
    fun c(role: DynamicColor) = Color(role.getArgb(scheme))
    // Same roles for both builders; only the defaults they fall back to differ.
    return if (dark) {
        darkColorScheme(
            primary = c(roles.primary()),
            onPrimary = c(roles.onPrimary()),
            primaryContainer = c(roles.primaryContainer()),
            onPrimaryContainer = c(roles.onPrimaryContainer()),
            inversePrimary = c(roles.inversePrimary()),
            secondary = c(roles.secondary()),
            onSecondary = c(roles.onSecondary()),
            secondaryContainer = c(roles.secondaryContainer()),
            onSecondaryContainer = c(roles.onSecondaryContainer()),
            tertiary = c(roles.tertiary()),
            onTertiary = c(roles.onTertiary()),
            tertiaryContainer = c(roles.tertiaryContainer()),
            onTertiaryContainer = c(roles.onTertiaryContainer()),
            background = c(roles.background()),
            onBackground = c(roles.onBackground()),
            surface = c(roles.surface()),
            onSurface = c(roles.onSurface()),
            surfaceVariant = c(roles.surfaceVariant()),
            onSurfaceVariant = c(roles.onSurfaceVariant()),
            surfaceTint = c(roles.surfaceTint()),
            inverseSurface = c(roles.inverseSurface()),
            inverseOnSurface = c(roles.inverseOnSurface()),
            error = c(roles.error()),
            onError = c(roles.onError()),
            errorContainer = c(roles.errorContainer()),
            onErrorContainer = c(roles.onErrorContainer()),
            outline = c(roles.outline()),
            outlineVariant = c(roles.outlineVariant()),
            scrim = c(roles.scrim()),
            surfaceBright = c(roles.surfaceBright()),
            surfaceContainer = c(roles.surfaceContainer()),
            surfaceContainerHigh = c(roles.surfaceContainerHigh()),
            surfaceContainerHighest = c(roles.surfaceContainerHighest()),
            surfaceContainerLow = c(roles.surfaceContainerLow()),
            surfaceContainerLowest = c(roles.surfaceContainerLowest()),
            surfaceDim = c(roles.surfaceDim()),
        )
    } else {
        lightColorScheme(
            primary = c(roles.primary()),
            onPrimary = c(roles.onPrimary()),
            primaryContainer = c(roles.primaryContainer()),
            onPrimaryContainer = c(roles.onPrimaryContainer()),
            inversePrimary = c(roles.inversePrimary()),
            secondary = c(roles.secondary()),
            onSecondary = c(roles.onSecondary()),
            secondaryContainer = c(roles.secondaryContainer()),
            onSecondaryContainer = c(roles.onSecondaryContainer()),
            tertiary = c(roles.tertiary()),
            onTertiary = c(roles.onTertiary()),
            tertiaryContainer = c(roles.tertiaryContainer()),
            onTertiaryContainer = c(roles.onTertiaryContainer()),
            background = c(roles.background()),
            onBackground = c(roles.onBackground()),
            surface = c(roles.surface()),
            onSurface = c(roles.onSurface()),
            surfaceVariant = c(roles.surfaceVariant()),
            onSurfaceVariant = c(roles.onSurfaceVariant()),
            surfaceTint = c(roles.surfaceTint()),
            inverseSurface = c(roles.inverseSurface()),
            inverseOnSurface = c(roles.inverseOnSurface()),
            error = c(roles.error()),
            onError = c(roles.onError()),
            errorContainer = c(roles.errorContainer()),
            onErrorContainer = c(roles.onErrorContainer()),
            outline = c(roles.outline()),
            outlineVariant = c(roles.outlineVariant()),
            scrim = c(roles.scrim()),
            surfaceBright = c(roles.surfaceBright()),
            surfaceContainer = c(roles.surfaceContainer()),
            surfaceContainerHigh = c(roles.surfaceContainerHigh()),
            surfaceContainerHighest = c(roles.surfaceContainerHighest()),
            surfaceContainerLow = c(roles.surfaceContainerLow()),
            surfaceContainerLowest = c(roles.surfaceContainerLowest()),
            surfaceDim = c(roles.surfaceDim()),
        )
    }
}

/** Every role eases to its new value when the scheme changes (Light ↔ Dark, a new accent). */
@Composable
private fun ColorScheme.animated(): ColorScheme = copy(
    primary = primary.animate(),
    onPrimary = onPrimary.animate(),
    primaryContainer = primaryContainer.animate(),
    onPrimaryContainer = onPrimaryContainer.animate(),
    inversePrimary = inversePrimary.animate(),
    secondary = secondary.animate(),
    onSecondary = onSecondary.animate(),
    secondaryContainer = secondaryContainer.animate(),
    onSecondaryContainer = onSecondaryContainer.animate(),
    tertiary = tertiary.animate(),
    onTertiary = onTertiary.animate(),
    tertiaryContainer = tertiaryContainer.animate(),
    onTertiaryContainer = onTertiaryContainer.animate(),
    background = background.animate(),
    onBackground = onBackground.animate(),
    surface = surface.animate(),
    onSurface = onSurface.animate(),
    surfaceVariant = surfaceVariant.animate(),
    onSurfaceVariant = onSurfaceVariant.animate(),
    surfaceTint = surfaceTint.animate(),
    inverseSurface = inverseSurface.animate(),
    inverseOnSurface = inverseOnSurface.animate(),
    error = error.animate(),
    onError = onError.animate(),
    errorContainer = errorContainer.animate(),
    onErrorContainer = onErrorContainer.animate(),
    outline = outline.animate(),
    outlineVariant = outlineVariant.animate(),
    scrim = scrim.animate(),
    surfaceBright = surfaceBright.animate(),
    surfaceContainer = surfaceContainer.animate(),
    surfaceContainerHigh = surfaceContainerHigh.animate(),
    surfaceContainerHighest = surfaceContainerHighest.animate(),
    surfaceContainerLow = surfaceContainerLow.animate(),
    surfaceContainerLowest = surfaceContainerLowest.animate(),
    surfaceDim = surfaceDim.animate(),
)

@Composable
private fun GalliumColors.animated(): GalliumColors = GalliumColors(
    success = success.animate(),
    onSuccess = onSuccess.animate(),
    successContainer = successContainer.animate(),
    onSuccessContainer = onSuccessContainer.animate(),
    warning = warning.animate(),
    onWarning = onWarning.animate(),
    warningContainer = warningContainer.animate(),
    onWarningContainer = onWarningContainer.animate(),
)

@Composable
private fun Color.animate(): Color = animateColorAsState(this, ColorChange, label = "theme").value

private val ColorChange = tween<Color>(Motion.LONG, easing = Motion.Standard)
