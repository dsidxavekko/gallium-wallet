package app.gallium.wallet.feature.send

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Turns what the date and time pickers return into one moment. The Material date picker speaks in
 * UTC midnight of the chosen day; the time picker in the phone's own clock.
 */
internal object ScheduleTime {
    /** A reminder less than this far ahead is "now": the person would just send it instead. */
    const val MIN_LEAD_MILLIS = 60_000L

    /** The chosen day plus [hour]:[minute] in [zone], or null if that is less than [MIN_LEAD_MILLIS] after [nowMillis]. */
    fun combine(pickedDateUtcMillis: Long, hour: Int, minute: Int, zone: ZoneId, nowMillis: Long): Long? {
        val date = Instant.ofEpochMilli(pickedDateUtcMillis).atZone(ZoneOffset.UTC).toLocalDate()
        val at = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone).toInstant().toEpochMilli()
        return at.takeIf { it >= nowMillis + MIN_LEAD_MILLIS }
    }

    /** Today in [zone], as the date picker wants it: UTC midnight of that calendar day. */
    fun todayForPicker(nowMillis: Long, zone: ZoneId): Long =
        dayOf(nowMillis, zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** The time the picker starts on: the next full hour, in [zone]. */
    fun suggestedHour(nowMillis: Long, zone: ZoneId): Int =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone).plusHours(1).hour

    /** The year of "today" in [zone]: the picker offers this year and the next. */
    fun yearOf(nowMillis: Long, zone: ZoneId): Int = dayOf(nowMillis, zone).year

    // Not LocalDate.ofInstant: that needs API 34, and minSdk is 31.
    private fun dayOf(nowMillis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
}
