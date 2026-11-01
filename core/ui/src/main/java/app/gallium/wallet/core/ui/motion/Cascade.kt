package app.gallium.wallet.core.ui.motion

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * One list's cascade: rows shown within a short window after it starts fade in and rise one after another.
 * Rows composed later (scrolled into view, added by a refresh) just appear, so a list never re-animates.
 */
@Stable
class Cascade internal constructor(internal val enabled: Boolean) {
    internal val startedAt = SystemClock.uptimeMillis()

    internal fun stillOpening(): Boolean = enabled && SystemClock.uptimeMillis() - startedAt < WINDOW_MILLIS
}

/**
 * A cascade that starts now: remember it where the list first gets its rows. It plays once per screen:
 * coming back to the screen (from a details page, after rotation) shows the rows in place.
 */
@Composable
fun rememberCascade(): Cascade {
    val enabled = LocalEntranceAnimations.current
    var played by rememberSaveable { mutableStateOf(false) }
    val cascade = remember { Cascade(enabled && !played) }
    LaunchedEffect(Unit) { played = true }
    return cascade
}

/** Row [index] of [cascade]: waits its turn, then fades in while rising into place. */
@Composable
fun Modifier.cascade(cascade: Cascade, index: Int): Modifier {
    val animate = remember { cascade.stillOpening() }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        delay(index.coerceIn(0, MAX_STEPS) * STEP_MILLIS)
        progress.animateTo(1f, tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate))
    }
    val rise = with(LocalDensity.current) { RISE.toPx() }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * rise
    }
}

private const val WINDOW_MILLIS = 600L
private const val STEP_MILLIS = 40L
private const val MAX_STEPS = 8
private val RISE = 16.dp
