package app.gallium.wallet.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/** "Now" for date labels. Screenshot tests pin it so "Today" stays today. */
val LocalClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

/** Which day an activity belongs to, relative to now: today, yesterday, or a plain date. */
sealed interface ActivityDay {
    data object Today : ActivityDay
    data object Yesterday : ActivityDay
    data class On(val date: LocalDate, val sameYear: Boolean) : ActivityDay
}

/** Pure date logic for activity labels. Formats follow the given locale (the app language). */
object ActivityDates {
    fun day(unixSeconds: Long, clock: Clock): ActivityDay {
        val today = LocalDate.now(clock)
        val date = at(unixSeconds, clock).toLocalDate()
        return when (date) {
            today -> ActivityDay.Today
            today.minusDays(1) -> ActivityDay.Yesterday
            else -> ActivityDay.On(date, sameYear = date.year == today.year)
        }
    }

    /** "12:00 PM" in the clock's time zone; 24-hour where the locale uses it ("12:00"). */
    fun time(unixSeconds: Long, clock: Clock, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
            .format(at(unixSeconds, clock))
            // Newer ICU puts a narrow no-break space before AM/PM; a plain space reads the same and stays testable.
            .replace('\u202F', ' ').replace('\u00A0', ' ')

    /** "Oct 29" this year, "Oct 29, 2025" otherwise (shape follows the locale). */
    fun date(day: ActivityDay.On, locale: Locale = Locale.getDefault()): String {
        val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale)
        val shown = if (day.sameYear) withoutYear(pattern) else pattern
        return DateTimeFormatter.ofPattern(shown, locale).format(day.date)
    }

    /** Drops the year field (and a literal suffix such as Russian "г.") plus the separators left around it. */
    internal fun withoutYear(pattern: String): String =
        pattern.replace(Regex("y+(\\s*'[^']*')?"), "").trim { it.isWhitespace() || it in ",./-年\u200F\u200E" }

    private fun at(unixSeconds: Long, clock: Clock): ZonedDateTime =
        Instant.ofEpochSecond(unixSeconds).atZone(clock.zone)
}

/** The app's current language (per-app locale on Android 13+), for date formats. */
@Composable
@ReadOnlyComposable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0]

/** "Today", "Yesterday", "Oct 29" — a header over one day of history. */
@Composable
@ReadOnlyComposable
fun dayLabel(day: ActivityDay): String = when (day) {
    ActivityDay.Today -> stringResource(R.string.date_today)
    ActivityDay.Yesterday -> stringResource(R.string.date_yesterday)
    is ActivityDay.On -> ActivityDates.date(day, appLocale())
}

/** "Today, 12:00 PM", "Yesterday, 6:40 PM", "Oct 29, 11:20 AM" in the phone's time zone. */
@Composable
@ReadOnlyComposable
fun activityDate(unixSeconds: Long): String {
    val clock = LocalClock.current
    return stringResource(R.string.date_and_time, dayLabel(ActivityDates.day(unixSeconds, clock)), ActivityDates.time(unixSeconds, clock, appLocale()))
}

/** "Oct 31, 2026, 12:00 PM": for what is read on another day, where "Today" would be wrong. */
@Composable
fun fullDate(unixSeconds: Long): String {
    val zone = LocalClock.current.zone
    return java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
        .withLocale(appLocale()).withZone(zone).format(java.time.Instant.ofEpochSecond(unixSeconds))
}

/** Just "12:00 PM": for rows under a day header. */
@Composable
@ReadOnlyComposable
fun activityTime(unixSeconds: Long): String = ActivityDates.time(unixSeconds, LocalClock.current, appLocale())
