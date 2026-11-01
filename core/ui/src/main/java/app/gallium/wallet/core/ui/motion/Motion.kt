package app.gallium.wallet.core.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Motion of the whole app, after the Material 3 motion guidelines: one set of curves and durations,
 * so every screen moves the same way. The system "Remove animations" setting turns all of it off.
 */
object Motion {
    /** Enters the screen: starts fast, settles slowly. */
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Leaves the screen: starts slowly, ends fast. */
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Moves within the screen. */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val SHORT = 150
    const val MEDIUM = 300
    const val LONG = 450

    /** How far the shared axis slides: a hint of direction, not a full page swipe. */
    const val AXIS_OFFSET_DP = 30

    /** Springs for small, physical things: a key press, a dot filling, a badge popping in. */
    fun <T> bouncy(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)
    fun <T> snappy(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
}

/**
 * False in screenshot tests: one-off entrance effects (a badge popping in, the PIN dots shaking) are
 * skipped, so a still image shows the final state.
 */
val LocalEntranceAnimations = staticCompositionLocalOf { true }

/** Direction of a step change in a multi-step flow. */
enum class StepMotion {
    /** Next step: slides in from the end. */
    Forward,

    /** Previous step: slides in from the start. */
    Back,

    /** A different kind of screen (sending, result): fades through with a slight zoom. */
    Through,

    /** Same screen, new data: no animation. */
    None,
}

/** Material shared X axis: forward slides content in from the right, back from the left. */
fun sharedAxisX(forward: Boolean, offsetPx: Int): ContentTransform {
    val sign = if (forward) 1 else -1
    val enter = slideInHorizontally(tween(Motion.MEDIUM, easing = Motion.Standard)) { sign * offsetPx } +
        fadeIn(tween(210, delayMillis = 90, easing = Motion.EmphasizedDecelerate))
    val exit = slideOutHorizontally(tween(Motion.MEDIUM, easing = Motion.Standard)) { -sign * offsetPx } +
        fadeOut(tween(90, easing = Motion.EmphasizedAccelerate))
    return enter togetherWith exit
}

/** Material fade through: the old content fades out, the new one fades in while growing from 92 %. */
fun fadeThrough(): ContentTransform {
    val enter = fadeIn(tween(210, delayMillis = 90, easing = Motion.EmphasizedDecelerate)) +
        scaleIn(tween(210, delayMillis = 90, easing = Motion.EmphasizedDecelerate), initialScale = 0.92f)
    val exit = fadeOut(tween(90, easing = Motion.EmphasizedAccelerate))
    return enter togetherWith exit
}

/** Opening a nested screen: it slides in along the shared X axis. */
fun forwardEnter(offsetPx: Int): EnterTransition = sharedAxisX(true, offsetPx).targetContentEnter
fun forwardExit(offsetPx: Int): ExitTransition = sharedAxisX(true, offsetPx).initialContentExit

/**
 * Going back, the screen just slides away to the right and the previous one is already there under it.
 * The back gesture scrubs the same slide.
 */
val backEnter: EnterTransition = EnterTransition.None
val backExit: ExitTransition = slideOutHorizontally(tween(Motion.MEDIUM, easing = Motion.Standard)) { it }

/**
 * Animates between the steps of a flow (onboarding, send). Steps with the same [key] are the same screen:
 * typing into it only recomposes, it never re-animates. [motion] tells which way the flow moved.
 */
@Composable
fun <S : Any> StepTransition(
    step: S,
    key: (S) -> Any,
    motion: (from: S, to: S) -> StepMotion,
    modifier: Modifier = Modifier,
    content: @Composable (S) -> Unit,
) {
    val offsetPx = axisOffsetPx()
    AnimatedContent(
        targetState = step,
        modifier = modifier,
        contentKey = key,
        contentAlignment = Alignment.TopCenter,
        transitionSpec = { stepTransform(motion(initialState, targetState), offsetPx) },
        label = "step",
    ) { content(it) }
}

private fun <S> AnimatedContentTransitionScope<S>.stepTransform(motion: StepMotion, offsetPx: Int): ContentTransform {
    val transform = when (motion) {
        StepMotion.Forward -> sharedAxisX(true, offsetPx)
        StepMotion.Back -> sharedAxisX(false, offsetPx)
        StepMotion.Through -> fadeThrough()
        StepMotion.None -> EnterTransition.None togetherWith ExitTransition.None
    }
    // Steps fill the screen; no size animation between them.
    return transform.using(SizeTransform(clip = false) { _, _ -> snapSize })
}

private val snapSize = tween<IntSize>(0)

/**
 * A short text that changes in place (a balance, a status): the new value slides up when [up] (or down),
 * the old one leaves the other way.
 */
fun <S> AnimatedContentTransitionScope<S>.valueChange(up: Boolean = true): ContentTransform {
    val sign = if (up) 1 else -1
    val spec = tween<IntOffset>(Motion.MEDIUM, easing = Motion.Standard)
    val enter = slideInVertically(spec) { sign * it / 2 } + fadeIn(tween(Motion.MEDIUM))
    val exit = slideOutVertically(spec) { -sign * it / 2 } + fadeOut(tween(Motion.SHORT))
    return (enter togetherWith exit).using(SizeTransform(clip = false))
}

/** [Motion.AXIS_OFFSET_DP] in pixels. */
@Composable
fun axisOffsetPx(): Int = with(LocalDensity.current) { Motion.AXIS_OFFSET_DP.dp.roundToPx() }
