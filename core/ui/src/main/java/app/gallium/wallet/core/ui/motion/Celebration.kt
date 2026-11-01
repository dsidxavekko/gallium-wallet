package app.gallium.wallet.core.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * A one-off burst around a success badge: two rings ripple out and small dots fly away and fade,
 * with a "confirm" haptic. Drawn outside its own bounds, so put it behind the badge at the badge's size.
 * [colors] tint the dots in turn; the rings use the first one.
 */
@Composable
fun SuccessBurst(colors: List<Color>, modifier: Modifier = Modifier, delayMillis: Long = 0) {
    val enabled = LocalEntranceAnimations.current
    val haptics = LocalHapticFeedback.current
    // Nothing to draw when entrance effects are off: the burst only exists while it plays.
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!enabled) return@LaunchedEffect
        delay(delayMillis)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        progress.animateTo(1f, tween(BURST_MILLIS, easing = Motion.EmphasizedDecelerate))
    }
    Canvas(modifier) {
        val p = progress.value
        if (p >= 1f || colors.isEmpty()) return@Canvas
        val center = Offset(size.width / 2, size.height / 2)
        val radius = size.minDimension / 2

        // Rings: the second one a little behind the first, both fading as they grow.
        repeat(RINGS) { i ->
            val t = ((p - i * RING_LAG) / (1f - RING_LAG)).coerceIn(0f, 1f)
            if (t > 0f && t < 1f) {
                drawCircle(
                    color = colors.first().copy(alpha = (1f - t) * 0.45f),
                    radius = radius * (1f + 0.9f * t),
                    center = center,
                    style = Stroke(width = 3.dp.toPx() * (1f - t * 0.6f)),
                )
            }
        }

        // Dots: evenly around the badge, three travel distances so it doesn't look like a clock face.
        val fade = (1f - ((p - 0.55f) / 0.45f)).coerceIn(0f, 1f)
        repeat(DOTS) { k ->
            val angle = Math.toRadians(k * 360.0 / DOTS + 15.0)
            val reach = radius * (1.05f + (0.75f + 0.2f * (k % 3)) * p)
            val dot = (if (k % 2 == 0) 4.dp else 3.dp).toPx() * (1f - p * 0.4f)
            drawCircle(
                color = colors[k % colors.size].copy(alpha = fade),
                radius = dot,
                center = Offset(center.x + reach * cos(angle).toFloat(), center.y + reach * sin(angle).toFloat()),
            )
        }
    }
}

private const val BURST_MILLIS = 900
private const val RINGS = 2
private const val RING_LAG = 0.15f
private const val DOTS = 12
