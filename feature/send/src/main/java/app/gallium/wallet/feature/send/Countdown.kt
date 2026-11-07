package app.gallium.wallet.feature.send

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The last chance to change your mind: counts [seconds] down to 1, then runs `onElapsed`.
 * [cancel] works until the count has run out; after that the send is under way and can't be stopped.
 */
internal class Countdown(
    private val scope: CoroutineScope,
    private val seconds: Int = SECONDS,
    private val tickMillis: Long = 1_000,
) {
    private var job: Job? = null
    private var elapsed = false

    /** Calls [onTick] with the seconds left (5, 4, …, 1), then [onElapsed]. Starting again drops the previous count. */
    fun start(onTick: (Int) -> Unit, onElapsed: suspend () -> Unit) {
        job?.cancel()
        elapsed = false
        job = scope.launch {
            for (left in seconds downTo 1) {
                onTick(left)
                delay(tickMillis)
            }
            elapsed = true
            onElapsed()
        }
    }

    /** True if the count was stopped in time; false if there was no count, or it has already run out. */
    fun cancel(): Boolean {
        val running = job?.takeIf { it.isActive } ?: return false
        if (elapsed) return false
        running.cancel()
        return true
    }

    companion object {
        const val SECONDS = 5
    }
}
