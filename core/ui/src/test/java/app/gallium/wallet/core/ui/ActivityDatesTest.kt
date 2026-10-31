package app.gallium.wallet.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ActivityDatesTest {
    // Oct 31, 2026, 12:00 UTC.
    private val noon = Instant.parse("2026-10-31T12:00:00Z")
    private val utc = Clock.fixed(noon, ZoneOffset.UTC)

    private fun at(iso: String) = Instant.parse(iso).epochSecond

    @Test
    fun today() {
        assertEquals(ActivityDay.Today, ActivityDates.day(at("2026-10-31T00:00:00Z"), utc))
        assertEquals(ActivityDay.Today, ActivityDates.day(at("2026-10-31T11:59:00Z"), utc))
    }

    @Test
    fun yesterdayEndsAtMidnight() {
        assertEquals(ActivityDay.Yesterday, ActivityDates.day(at("2026-10-30T23:59:59Z"), utc))
        assertEquals(ActivityDay.Yesterday, ActivityDates.day(at("2026-10-30T00:00:00Z"), utc))
    }

    @Test
    fun olderThisYear() {
        val day = ActivityDates.day(at("2026-10-29T08:00:00Z"), utc)
        assertEquals(ActivityDay.On(LocalDate.of(2026, 10, 29), sameYear = true), day)
        assertEquals("Oct 29", ActivityDates.date(day as ActivityDay.On))
    }

    @Test
    fun otherYearShowsTheYear() {
        val day = ActivityDates.day(at("2025-12-31T20:00:00Z"), utc) as ActivityDay.On
        assertEquals(false, day.sameYear)
        assertEquals("Dec 31, 2025", ActivityDates.date(day))
    }

    @Test
    fun timeZoneDecidesTheDay() {
        // 23:30 UTC on Oct 30 is already Oct 31 in Kyiv (UTC+2 in late October).
        val kyiv = Clock.fixed(noon, ZoneId.of("Europe/Kyiv"))
        assertEquals(ActivityDay.Today, ActivityDates.day(at("2026-10-30T23:30:00Z"), kyiv))
        assertEquals(ActivityDay.Yesterday, ActivityDates.day(at("2026-10-30T23:30:00Z"), utc))
    }

    @Test
    fun timeFormat() {
        assertEquals("12:00 PM", ActivityDates.time(at("2026-10-31T12:00:00Z"), utc))
        assertEquals("9:05 AM", ActivityDates.time(at("2026-10-31T09:05:00Z"), utc))
    }
}
