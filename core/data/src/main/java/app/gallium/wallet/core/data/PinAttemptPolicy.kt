package app.gallium.wallet.core.data

/** A moment in time as seen by the device. [elapsedMillis] can't be changed by the user but resets on reboot. */
data class DeviceTime(val wallMillis: Long, val elapsedMillis: Long, val bootCount: Int)

/** Wrong PIN entries in a row and when the last one happened. */
data class PinAttempts(
    val failures: Int = 0,
    val lastFailure: DeviceTime? = null,
)

/**
 * Wrong-PIN throttling: [FREE_ATTEMPTS] tries without waiting, then growing pauses.
 * The wallet is never wiped — a beginner who forgets the PIN still has the phrase on paper,
 * and a wipe would also hand an attacker a way to destroy the wallet.
 */
object PinAttemptPolicy {
    const val FREE_ATTEMPTS = 5
    private val DELAYS_MILLIS = listOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

    /** Pause required after [failures] wrong entries in a row. */
    fun delayAfter(failures: Int): Long =
        if (failures < FREE_ATTEMPTS) 0 else DELAYS_MILLIS[minOf(failures - FREE_ATTEMPTS, DELAYS_MILLIS.lastIndex)]

    /** How long the user still has to wait before the next try; 0 when a try is allowed now. */
    fun remainingLockout(attempts: PinAttempts, now: DeviceTime): Long {
        val delay = delayAfter(attempts.failures)
        val last = attempts.lastFailure ?: return 0
        if (delay == 0L) return 0
        // Same boot: the monotonic clock can't be moved by changing the system time.
        // After a reboot only the wall clock is left, and it can be set forward in the phone's settings. So no more
        // time counts than has certainly passed since this boot; if the wall clock went backwards, the full pause applies.
        val passed = if (last.bootCount == now.bootCount) {
            now.elapsedMillis - last.elapsedMillis
        } else {
            val wall = now.wallMillis - last.wallMillis
            if (wall < 0) wall else minOf(wall, now.elapsedMillis)
        }
        return if (passed < 0) delay else maxOf(0, delay - passed)
    }

    fun afterFailure(attempts: PinAttempts, now: DeviceTime): PinAttempts =
        PinAttempts(failures = attempts.failures + 1, lastFailure = now)

    /** Tries left before the first pause kicks in. */
    fun freeAttemptsLeft(attempts: PinAttempts): Int = maxOf(0, FREE_ATTEMPTS - attempts.failures)
}
