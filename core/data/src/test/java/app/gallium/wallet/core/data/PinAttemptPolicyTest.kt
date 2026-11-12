package app.gallium.wallet.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PinAttemptPolicyTest {

    private fun time(wall: Long, elapsed: Long, boot: Int = 1) = DeviceTime(wall, elapsed, boot)

    private fun failures(count: Int, at: DeviceTime): PinAttempts {
        var attempts = PinAttempts()
        repeat(count) { attempts = PinAttemptPolicy.afterFailure(attempts, at) }
        return attempts
    }

    @Test
    fun firstFiveTriesHaveNoPause() {
        val t = time(1_000_000, 5_000)
        for (n in 0 until PinAttemptPolicy.FREE_ATTEMPTS) {
            assertEquals(0, PinAttemptPolicy.remainingLockout(failures(n, t), t))
        }
        assertEquals(1, PinAttemptPolicy.freeAttemptsLeft(failures(4, t)))
        assertEquals(0, PinAttemptPolicy.freeAttemptsLeft(failures(5, t)))
    }

    @Test
    fun pausesGrowAndCapAtOneHour() {
        assertEquals(30_000L, PinAttemptPolicy.delayAfter(5))
        assertEquals(60_000L, PinAttemptPolicy.delayAfter(6))
        assertEquals(5 * 60_000L, PinAttemptPolicy.delayAfter(7))
        assertEquals(15 * 60_000L, PinAttemptPolicy.delayAfter(8))
        assertEquals(60 * 60_000L, PinAttemptPolicy.delayAfter(9))
        assertEquals(60 * 60_000L, PinAttemptPolicy.delayAfter(50))
    }

    @Test
    fun pauseRunsDownOnTheMonotonicClock() {
        val failedAt = time(1_000_000, 5_000)
        val attempts = failures(5, failedAt)
        assertEquals(30_000L, PinAttemptPolicy.remainingLockout(attempts, failedAt))
        assertEquals(10_000L, PinAttemptPolicy.remainingLockout(attempts, time(1_020_000, 25_000)))
        assertEquals(0L, PinAttemptPolicy.remainingLockout(attempts, time(1_030_000, 35_000)))
    }

    @Test
    fun movingTheWallClockForwardDoesNotSkipThePauseInTheSameBoot() {
        val failedAt = time(1_000_000, 5_000)
        val attempts = failures(5, failedAt)
        val clockMovedAhead = time(99_000_000, 6_000)
        assertEquals(29_000L, PinAttemptPolicy.remainingLockout(attempts, clockMovedAhead))
    }

    @Test
    fun afterRebootTheWallClockIsUsed() {
        val failedAt = time(1_000_000, 5_000, boot = 1)
        val attempts = failures(5, failedAt)
        // Up a minute since the reboot, 10 s by the wall clock: the wall clock is believed.
        val afterReboot = time(1_010_000, 60_000, boot = 2)
        assertEquals(20_000L, PinAttemptPolicy.remainingLockout(attempts, afterReboot))
    }

    @Test
    fun clockSetForwardAndARebootDoNotSkipThePause() {
        val failedAt = time(1_000_000, 5_000, boot = 1)
        val attempts = failures(9, failedAt) // a one-hour pause
        // Clock set two hours ahead, then a reboot: the phone has only been up for a minute.
        val cheated = time(1_000_000 + 2 * 3_600_000L, 60_000, boot = 2)
        assertEquals(3_600_000L - 60_000L, PinAttemptPolicy.remainingLockout(attempts, cheated))
    }

    @Test
    fun wallClockMovedBackAfterRebootGivesTheFullPause() {
        val failedAt = time(1_000_000, 5_000, boot = 1)
        val attempts = failures(6, failedAt)
        val rewound = time(500_000, 2_000, boot = 2)
        assertEquals(60_000L, PinAttemptPolicy.remainingLockout(attempts, rewound))
    }
}
