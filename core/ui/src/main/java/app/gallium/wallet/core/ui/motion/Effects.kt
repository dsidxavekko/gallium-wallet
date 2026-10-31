package app.gallium.wallet.core.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.delay

/** Shrinks a little while pressed and springs back: the key or button feels physical. */
@Composable
fun Modifier.pressScale(interaction: InteractionSource, pressedScale: Float = 0.94f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) pressedScale else 1f, Motion.bouncy(), label = "press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** Pops in from small with a light bounce the first time it is shown (a result badge, a welcome logo). */
@Composable
fun Modifier.popIn(delayMillis: Long = 0): Modifier {
    val enabled = LocalEntranceAnimations.current
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!enabled) return@LaunchedEffect
        delay(delayMillis)
        progress.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow))
    }
    return graphicsLayer {
        val p = progress.value
        val scale = 0.5f + 0.5f * p
        scaleX = scale
        scaleY = scale
        alpha = p.coerceIn(0f, 1f)
    }
}

/**
 * Shakes sideways when [trigger] turns true (a wrong PIN), with a "reject" haptic. Like a head shake:
 * the user sees and feels that it didn't work, without reading the message.
 */
@Composable
fun Modifier.shakeOn(trigger: Boolean): Modifier {
    val enabled = LocalEntranceAnimations.current
    val haptics = LocalHapticFeedback.current
    val offset = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (!trigger || !enabled) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        offset.animateTo(
            0f,
            keyframes {
                durationMillis = 420
                16f at 60
                -14f at 130
                10f at 200
                -6f at 270
                3f at 340
            },
        )
    }
    return graphicsLayer { translationX = offset.value * density }
}

/**
 * The "check" symbol drawn stroke by stroke: the success moment of a payment or a new wallet.
 * Same geometry as Material Symbols `check`, in a 24 × 24 box.
 */
@Composable
fun AnimatedCheck(color: Color, modifier: Modifier = Modifier, delayMillis: Long = 0) {
    val enabled = LocalEntranceAnimations.current
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!enabled) return@LaunchedEffect
        delay(delayMillis)
        progress.animateTo(1f, tween(Motion.LONG, easing = Motion.EmphasizedDecelerate))
    }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val check = Path().apply {
            moveTo(4.55f * unit, 11.6f * unit)
            lineTo(9.55f * unit, 16.6f * unit)
            lineTo(19.45f * unit, 6.7f * unit)
        }
        measure.setPath(check, false)
        segment.reset()
        measure.getSegment(0f, measure.length * progress.value, segment, true)
        drawPath(segment, color, style = Stroke(width = 2f * unit, cap = StrokeCap.Square, join = StrokeJoin.Miter))
    }
}
