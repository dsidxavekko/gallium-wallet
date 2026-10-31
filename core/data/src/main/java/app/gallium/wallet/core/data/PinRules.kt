package app.gallium.wallet.core.data

/** What counts as an acceptable app PIN. */
object PinRules {
    const val LENGTH = 6

    fun isWellFormed(pin: CharArray): Boolean = pin.size == LENGTH && pin.all { it in '0'..'9' }

    /** Rejects PINs that are guessed first: one repeated digit (111111) and straight runs (123456, 987654). */
    fun isWeak(pin: CharArray): Boolean {
        if (!isWellFormed(pin)) return true
        val steps = pin.toList().zipWithNext { a, b -> b - a }.toSet()
        return steps == setOf(0) || steps == setOf(1) || steps == setOf(-1)
    }
}
