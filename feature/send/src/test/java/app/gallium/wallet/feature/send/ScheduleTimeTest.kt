package app.gallium.wallet.feature.send

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleTimeTest {

    private val kyiv = ZoneId.of("Europe/Kyiv")
    private val newYork = ZoneId.of("America/New_York")

    private fun millis(zone: ZoneId, y: Int, m: Int, d: Int, h: Int, min: Int) =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    /** What the Material date picker returns for a calendar day: UTC midnight. */
    private fun picked(y: Int, m: Int, d: Int) = millis(ZoneId.of("UTC"), y, m, d, 0, 0)

    @Test
    fun combinesTheDayWithTheTimeInThePhonesZone() {
        val now = millis(kyiv, 2026, 11, 7, 12, 0)
        val at = ScheduleTime.combine(picked(2026, 11, 12), 9, 30, kyiv, now)
        assertEquals(millis(kyiv, 2026, 11, 12, 9, 30), at)
    }

    @Test
    fun theSameDayMeansADifferentMomentInAnotherZone() {
        val now = millis(newYork, 2026, 11, 7, 12, 0)
        assertEquals(millis(newYork, 2026, 11, 12, 9, 30), ScheduleTime.combine(picked(2026, 11, 12), 9, 30, newYork, now))
    }

    @Test
    fun refusesTheNextFewSecondsAndThePast() {
        val now = millis(kyiv, 2026, 11, 7, 12, 0)
        assertNull(ScheduleTime.combine(picked(2026, 11, 7), 11, 0, kyiv, now))
        assertNull(ScheduleTime.combine(picked(2026, 11, 7), 12, 0, kyiv, now))
        // Just under a minute ahead is still too soon; a full minute is fine.
        assertNull(ScheduleTime.combine(picked(2026, 11, 7), 12, 0, kyiv, now - 59_000))
        assertEquals(millis(kyiv, 2026, 11, 7, 12, 1), ScheduleTime.combine(picked(2026, 11, 7), 12, 1, kyiv, now))
    }

    @Test
    fun todayForThePickerIsTheLocalCalendarDay() {
        // 00:30 on Nov 8 in Kyiv is still Nov 7 in UTC, but the person's today is Nov 8.
        val now = millis(kyiv, 2026, 11, 8, 0, 30)
        assertEquals(picked(2026, 11, 8), ScheduleTime.todayForPicker(now, kyiv))
    }

    @Test
    fun suggestsTheNextFullHour() {
        assertEquals(13, ScheduleTime.suggestedHour(millis(kyiv, 2026, 11, 7, 12, 40), kyiv))
        assertEquals(0, ScheduleTime.suggestedHour(millis(kyiv, 2026, 11, 7, 23, 10), kyiv))
    }
}
