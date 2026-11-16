package app.gallium.wallet.core.data

/** What counts as an acceptable app PIN. */
object PinRules {
    const val LENGTH = 6

    fun isWellFormed(pin: CharArray): Boolean = pin.size == LENGTH && pin.all { it in '0'..'9' }

    /**
     * Rejects PINs that are guessed first: one repeated digit (111111), straight runs (123456, 987654), a repeated
     * pair or triple (121212, 123123), doubled digits (112233) and dates (see [looksLikeDate]).
     */
    fun isWeak(pin: CharArray): Boolean {
        if (!isWellFormed(pin)) return true
        val steps = pin.toList().zipWithNext { a, b -> b - a }.toSet()
        if (steps == setOf(0) || steps == setOf(1) || steps == setOf(-1)) return true
        val repeatsPair = (2 until LENGTH).all { pin[it] == pin[it - 2] }
        val repeatsTriple = (3 until LENGTH).all { pin[it] == pin[it - 3] }
        val doubled = (0 until LENGTH step 2).all { pin[it] == pin[it + 1] }
        return repeatsPair || repeatsTriple || doubled || looksLikeDate(pin)
    }

    /**
     * Birthdays and anniversaries are the next thing tried after the patterns above, and a thief often knows them.
     * True when the six digits read as a date in any common order: DDMMYY, MMDDYY, YYMMDD (any two-digit year), or a
     * month with a four-digit year from 1900 to 2100 (MMYYYY, YYYYMM). Roughly one PIN in ten is turned away.
     */
    private fun looksLikeDate(pin: CharArray): Boolean {
        val first = twoDigits(pin, 0)
        val second = twoDigits(pin, 2)
        val third = twoDigits(pin, 4)
        return isDayAndMonth(day = first, month = second) ||
            isDayAndMonth(day = second, month = first) ||
            isDayAndMonth(day = third, month = second) ||
            (first in 1..12 && second * 100 + third in YEARS) ||
            (first * 100 + second in YEARS && third in 1..12)
    }

    private fun twoDigits(pin: CharArray, at: Int) = (pin[at] - '0') * 10 + (pin[at + 1] - '0')

    /** February counts 29 days: the year is only two digits, so a leap day is possible. */
    private fun isDayAndMonth(day: Int, month: Int) = month in 1..12 && day in 1..DAYS_IN_MONTH[month - 1]

    private val YEARS = 1900..2100
    private val DAYS_IN_MONTH = intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
}
