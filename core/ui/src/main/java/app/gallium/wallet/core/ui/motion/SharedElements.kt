@file:OptIn(ExperimentalSharedTransitionApi::class)

package app.gallium.wallet.core.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/**
 * Shared-element transitions between screens: a history row's icon, title and amount fly into the details
 * header; the Send / Receive buttons grow into their screens. The nav host provides both scopes; anywhere
 * else (previews, screenshot tests) the modifiers below do nothing.
 */
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The enter / exit animation of the current nav destination. */
val LocalNavAnimatedScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Keys that tie the two ends of a transition together. */
object SharedKeys {
    fun activityIcon(hash: String) = "activity-icon-$hash"
    fun activityTitle(hash: String) = "activity-title-$hash"
    fun activityAmount(hash: String) = "activity-amount-$hash"
    const val SEND = "send-screen"
    const val RECEIVE = "receive-screen"
}

/** Same element on both screens (an icon): it moves and resizes from one place to the other. */
@Composable
fun Modifier.sharedElementWith(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    return with(shared) {
        this@sharedElementWith.sharedElement(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            boundsTransform = MoveBounds,
        )
    }
}

/**
 * The same text in another size ("Sent to Anna" in a row and as a title): drawn once and scaled between
 * the two places, so it never re-wraps mid-flight.
 */
@Composable
fun Modifier.sharedTextWith(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    return with(shared) {
        this@sharedTextWith.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            boundsTransform = MoveBounds,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
        )
    }
}

/** What ties a button's background and label to the screen it grows into. */
class SharedContainer internal constructor(internal val state: SharedTransitionScope.SharedContentState?)

/** The container of the button with [key]; does nothing outside the nav host. */
@Composable
fun rememberSharedContainer(key: Any): SharedContainer {
    val shared = LocalSharedTransitionScope.current
    return SharedContainer(shared?.run { rememberSharedContentState(key) })
}

/**
 * Material container transform, the button's end: on the way to its screen the button's background grows, while
 * the label (see [fadesAsContainerGrows]) keeps its size and fades. The way back is the usual slide, so the back
 * gesture never drags a screen-sized button around.
 */
@Composable
fun Modifier.sharedContainerButton(container: SharedContainer, shape: Shape = ContainerShape): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val state = container.state ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    // Coming back to this screen: nothing to grow, the button just stands in its place.
    if (nav.transition.currentState == EnterExitState.PreEnter) return this
    return with(shared) {
        this@sharedContainerButton.sharedBounds(
            sharedContentState = state,
            animatedVisibilityScope = nav,
            // Solid for the whole way: the screen fades in on top of it.
            enter = EnterTransition.None,
            exit = ExitTransition.None,
            boundsTransform = ContainerBounds,
            // Laid out again at every size instead of scaled: scaling blew the label up to the width of the window.
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

/** The screen's end of [sharedContainerButton]: full size from the start, seen through the growing container. */
@Composable
fun Modifier.sharedContainerScreen(key: Any, shape: Shape = ContainerShape): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    // Leaving: the screen slides away like any other.
    if (nav.transition.targetState == EnterExitState.PostExit) return this
    return with(shared) {
        this@sharedContainerScreen.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            enter = fadeIn(tween(Motion.MEDIUM, delayMillis = Motion.SHORT / 2, easing = Motion.EmphasizedDecelerate)),
            exit = ExitTransition.None,
            boundsTransform = ContainerBounds,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.None, Alignment.TopCenter),
            clipInOverlayDuringTransition = OverlayClip(shape),
            zIndexInOverlay = 1f,
        )
    }
}

/** The label of a [sharedContainerButton]: gone before the growing background shows how small it is. */
@Composable
fun Modifier.fadesAsContainerGrows(container: SharedContainer): Modifier {
    val state = container.state ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    val alpha by nav.transition.animateFloat(transitionSpec = { tween(Motion.SHORT, easing = Motion.Standard) }, label = "label") {
        // Only on the way to the button's own screen; for any other screen the whole page slides with its labels.
        if (it == EnterExitState.PostExit && state.isMatchFound) 0f else 1f
    }
    return graphicsLayer { this.alpha = alpha }
}

private val MoveBounds = BoundsTransform { _, _ -> tween(Motion.MEDIUM + 100, easing = Motion.Standard) }
private val ContainerBounds = BoundsTransform { _, _ -> tween(Motion.LONG, easing = Motion.Standard) }

/** A pill on a 56dp button; small rounded corners once it fills the window. */
private val ContainerShape = RoundedCornerShape(28.dp)
