package app.gallium.wallet.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "Now" for date labels. Screenshot tests pin it so "Today" stays today. */
val LocalClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

/** Which day an activity belongs to, relative to now: today, yesterday, or a plain date. */
sealed interface ActivityDay {
    data object Today : ActivityDay
    data object Yesterday : ActivityDay
    data class On(val date: LocalDate, val sameYear: Boolean) : ActivityDay
}

/** Pure date logic for activity labels (English-only UI in v1, so a fixed US format). */
object ActivityDates {
    private val time = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dayThisYear = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val dayOtherYear = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    fun day(unixSeconds: Long, clock: Clock): ActivityDay {
        val today = LocalDate.now(clock)
        val date = at(unixSeconds, clock).toLocalDate()
        return when (date) {
            today -> ActivityDay.Today
            today.minusDays(1) -> ActivityDay.Yesterday
            else -> ActivityDay.On(date, sameYear = date.year == today.year)
        }
    }

    /** "12:00 PM" in the clock's time zone. */
    fun time(unixSeconds: Long, clock: Clock): String = time.format(at(unixSeconds, clock))

    /** "Oct 29" this year, "Oct 29, 2025" otherwise. */
    fun date(day: ActivityDay.On): String = (if (day.sameYear) dayThisYear else dayOtherYear).format(day.date)

    private fun at(unixSeconds: Long, clock: Clock): ZonedDateTime =
        Instant.ofEpochSecond(unixSeconds).atZone(clock.zone)
}

/** "Today", "Yesterday", "Oct 29" — a header over one day of history. */
@Composable
@ReadOnlyComposable
fun dayLabel(day: ActivityDay): String = when (day) {
    ActivityDay.Today -> stringResource(R.string.date_today)
    ActivityDay.Yesterday -> stringResource(R.string.date_yesterday)
    is ActivityDay.On -> ActivityDates.date(day)
}

/** "Today, 12:00 PM", "Yesterday, 6:40 PM", "Oct 29, 11:20 AM" in the phone's time zone. */
@Composable
@ReadOnlyComposable
fun activityDate(unixSeconds: Long): String {
    val clock = LocalClock.current
    return stringResource(R.string.date_and_time, dayLabel(ActivityDates.day(unixSeconds, clock)), ActivityDates.time(unixSeconds, clock))
}

/** Just "12:00 PM": for rows under a day header. */
@Composable
@ReadOnlyComposable
fun activityTime(unixSeconds: Long): String = ActivityDates.time(unixSeconds, LocalClock.current)
