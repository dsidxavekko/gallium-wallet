package app.gallium.wallet.core.ui

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations

/**
 * An indeterminate [CircularProgressIndicator] that holds still in screenshot tests.
 *
 * A spinning indicator never lets Compose go idle, so a screenshot test renders frame after frame
 * until it gives up waiting: tens of minutes per screen on a slow CI machine. Like [shimmer], screenshot
 * tests get a still frame instead.
 */
@Composable
fun Spinner(
    modifier: Modifier = Modifier,
    color: Color = ProgressIndicatorDefaults.circularColor,
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth,
) {
    if (LocalEntranceAnimations.current) {
        CircularProgressIndicator(modifier = modifier, color = color, strokeWidth = strokeWidth)
    } else {
        CircularProgressIndicator(
            progress = { STILL_PROGRESS },
            modifier = modifier,
            color = color,
            strokeWidth = strokeWidth,
            trackColor = ProgressIndicatorDefaults.circularIndeterminateTrackColor,
        )
    }
}

private const val STILL_PROGRESS = 0.3f
