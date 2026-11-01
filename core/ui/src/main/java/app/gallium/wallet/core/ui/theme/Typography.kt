package app.gallium.wallet.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val base = Typography()

/** Same-width digits, so amounts don't jitter while they update or are typed. */
private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/**
 * Default M3 type scale. Display and headline styles (balances, amounts) use tabular digits;
 * display styles are slightly bolder so dollar amounts stand out. Body text is tracked a little tighter
 * than the M3 default: the app explains things in full sentences, and 0.5sp spreads them out.
 */
val GalliumTypography = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Medium).tabular(),
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.Medium).tabular(),
    displaySmall = base.displaySmall.tabular(),
    headlineLarge = base.headlineLarge.tabular(),
    headlineMedium = base.headlineMedium.tabular(),
    headlineSmall = base.headlineSmall.tabular(),
    bodyLarge = base.bodyLarge.copy(letterSpacing = 0.25.sp),
    bodyMedium = base.bodyMedium.copy(letterSpacing = 0.15.sp),
)
