package app.gallium.wallet.feature.lock

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import app.gallium.wallet.core.ui.motion.Motion

/**
 * Shows [content] (the lock screen) in its own full-screen window while [locked].
 *
 * A window of its own, not a layer over the app: it takes input focus, so a hardware keyboard cannot Tab or Enter
 * into the app underneath, and it sits above any dialog that was open when the app locked. Locking is instant, so
 * the wallet never shows through; unlocking fades the lock away.
 */
@Composable
fun LockOverlay(locked: Boolean, content: @Composable () -> Unit = { LockScreen() }) {
    val visibility = remember { MutableTransitionState(locked) }
    visibility.targetState = locked
    // Kept until the exit animation has finished.
    if (!locked && visibility.isIdle && !visibility.currentState) return

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            securePolicy = SecureFlagPolicy.SecureOn,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.apply {
                // Appears at once, without the dialog's zoom-in, and without dimming: the lock is opaque anyway.
                setWindowAnimations(0)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
        }
        AnimatedVisibility(
            visibleState = visibility,
            enter = EnterTransition.None,
            exit = fadeOut(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate)) +
                scaleOut(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate), targetScale = 1.06f),
        ) { content() }
    }
}
