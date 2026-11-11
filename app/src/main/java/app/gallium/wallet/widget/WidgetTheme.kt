package app.gallium.wallet.widget

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.glance.color.ColorProviders
import androidx.glance.material3.ColorProviders
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.ui.theme.seededColorScheme
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** The widget in the app's own colors: the theme and accent chosen in Settings → Appearance. */
@Singleton
class WidgetTheme @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
) {
    /**
     * Null means "the system's own Material You": wallpaper colors, light or dark with the phone. Glance then
     * uses color resources, so the widget follows a new wallpaper or the night mode at once, without a redraw.
     * A fixed accent or a forced light / dark theme is worked out here instead.
     */
    val colors: Flow<ColorProviders?> = combine(settings.themeMode, settings.accentColor) { mode, accent ->
        if (mode == ThemeMode.SYSTEM && accent == AccentColor.WALLPAPER) return@combine null
        val seed = accent.seed?.toInt()
        fun scheme(dark: Boolean): ColorScheme = when {
            seed != null -> seededColorScheme(seed, dark)
            dark -> dynamicDarkColorScheme(context)
            else -> dynamicLightColorScheme(context)
        }
        when (mode) {
            ThemeMode.SYSTEM -> ColorProviders(light = scheme(false), dark = scheme(true))
            ThemeMode.LIGHT -> scheme(false).let { ColorProviders(light = it, dark = it) }
            // Black is the dark palette here too: a pure black tile would look like a hole on most wallpapers.
            ThemeMode.DARK, ThemeMode.BLACK -> scheme(true).let { ColorProviders(light = it, dark = it) }
        }
    }
}
