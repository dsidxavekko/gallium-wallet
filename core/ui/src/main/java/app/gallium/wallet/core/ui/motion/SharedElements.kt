@file:OptIn(ExperimentalSharedTransitionApi::class)

package app.gallium.wallet.core.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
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

/**
 * Material container transform: a button grows into the screen it opens (and shrinks back on return).
 * The two contents cross-fade inside the growing container, clipped to [shape].
 */
@Composable
fun Modifier.sharedContainerWith(key: Any, shape: Shape = ContainerShape): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val nav = LocalNavAnimatedScope.current ?: return this
    return with(shared) {
        this@sharedContainerWith.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            enter = fadeIn(tween(Motion.MEDIUM, delayMillis = Motion.SHORT / 2, easing = Motion.EmphasizedDecelerate)),
            exit = fadeOut(tween(Motion.SHORT, easing = Motion.EmphasizedAccelerate)),
            boundsTransform = ContainerBounds,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

private val MoveBounds = BoundsTransform { _, _ -> tween(Motion.MEDIUM + 100, easing = Motion.Standard) }
private val ContainerBounds = BoundsTransform { _, _ -> tween(Motion.LONG, easing = Motion.Standard) }

/** A pill on a 56dp button; small rounded corners once it fills the window. */
private val ContainerShape = RoundedCornerShape(28.dp)
