package app.gallium.wallet.core.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations

/**
 * A placeholder shape with a soft highlight sweeping across: something is on its way, and this is roughly
 * where it will be. Shown instead of a spinner while content (a balance, a list) loads.
 */
@Composable
fun Modifier.shimmer(
    base: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    highlight: Color = MaterialTheme.colorScheme.surfaceBright,
): Modifier {
    // Screenshot tests get a still frame.
    val sweep: State<Float> = if (LocalEntranceAnimations.current) {
        rememberInfiniteTransition(label = "shimmer").animateFloat(
            initialValue = -1f,
            targetValue = 2f,
            animationSpec = infiniteRepeatable(tween(SWEEP_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "sweep",
        )
    } else {
        remember { mutableFloatStateOf(0.5f) }
    }
    return drawBehind {
        val width = size.width
        val x = sweep.value * width
        drawRect(
            Brush.linearGradient(
                colors = listOf(base, highlight, base),
                start = Offset(x - width / 2, 0f),
                end = Offset(x + width / 2, 0f),
            ),
        )
    }
}

/** One placeholder block; [base] / [highlight] tint it for a colored card. */
@Composable
fun SkeletonBox(
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    base: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    highlight: Color = MaterialTheme.colorScheme.surfaceBright,
) {
    Box(modifier.size(width, height).clip(shape).shimmer(base, highlight))
}

/** A placeholder [ListGroup] row: a circle and two lines, the size of a real row. */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.loading)
    GroupedTile(modifier.semantics { contentDescription = loading }) {
        Row(
            Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SkeletonBox(40.dp, 40.dp, shape = CircleShape)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonBox(160.dp, 14.dp)
                SkeletonBox(96.dp, 12.dp)
            }
            Box(Modifier.weight(1f))
            SkeletonBox(64.dp, 14.dp)
        }
    }
}

private const val SWEEP_MILLIS = 1300
