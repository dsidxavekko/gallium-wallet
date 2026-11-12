package app.gallium.wallet.core.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

/**
 * Blocks screenshots and screen recording (FLAG_SECURE) while [content] is shown.
 *
 * Counted per window: during an animated step change two secure screens are on screen at once, and the
 * one leaving must not clear the flag of the one arriving.
 */
@Composable
fun SecureWindow(content: @Composable () -> Unit) {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.let(SecureFlag::acquire)
        onDispose { window?.let(SecureFlag::release) }
    }
    content()
}

/**
 * FLAG_SECURE with a count per window, so independent holders (screens, the activity while it pauses) never clear
 * each other's flag. Main thread only, like all composition effects.
 */
object SecureFlag {
    private val holders = WeakHashMap<Window, Int>()

    fun acquire(window: Window) {
        val count = holders[window] ?: 0
        if (count == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        holders[window] = count + 1
    }

    fun release(window: Window) {
        val count = (holders[window] ?: 1) - 1
        if (count <= 0) {
            holders.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            holders[window] = count
        }
    }
}
