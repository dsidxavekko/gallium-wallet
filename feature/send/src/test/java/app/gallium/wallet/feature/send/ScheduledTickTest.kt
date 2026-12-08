package app.gallium.wallet.feature.send

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledTickTest {

    @Test
    fun wakesWhenTheNextTransferFallsDue() = assertEquals(5_000L, ScheduledTick.untilNext(now = 100_000, dueTimes = listOf(105_000, 200_000)))

    @Test
    fun neverSleepsLongerThanTheCap() = assertEquals(ScheduledTick.MAX_MILLIS, ScheduledTick.untilNext(now = 0, dueTimes = listOf(10_000_000)))

    @Test
    fun transfersAlreadyDueDoNotSpinTheLoop() = assertEquals(ScheduledTick.MAX_MILLIS, ScheduledTick.untilNext(now = 100_000, dueTimes = listOf(50_000, 100_000)))

    @Test
    fun anEmptyListUsesTheCap() = assertEquals(ScheduledTick.MAX_MILLIS, ScheduledTick.untilNext(now = 0, dueTimes = emptyList()))
}
