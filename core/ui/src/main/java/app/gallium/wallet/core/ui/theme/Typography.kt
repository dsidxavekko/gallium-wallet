package app.gallium.wallet.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight

private val base = Typography()

/** Default M3 type scale; display styles are slightly bolder so dollar amounts stand out. */
val GalliumTypography = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Medium),
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.Medium),
)
