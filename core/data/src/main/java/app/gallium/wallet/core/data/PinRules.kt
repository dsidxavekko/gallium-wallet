package app.gallium.wallet.core.data

/** What counts as an acceptable app PIN. */
object PinRules {
    const val LENGTH = 6

    fun isWellFormed(pin: CharArray): Boolean = pin.size == LENGTH && pin.all { it in '0'..'9' }

    /**
     * Rejects PINs that are guessed first: one repeated digit (111111), straight runs (123456, 987654), a repeated
     * pair or triple (121212, 123123) and doubled digits (112233).
     */
    fun isWeak(pin: CharArray): Boolean {
        if (!isWellFormed(pin)) return true
        val steps = pin.toList().zipWithNext { a, b -> b - a }.toSet()
        if (steps == setOf(0) || steps == setOf(1) || steps == setOf(-1)) return true
        val repeatsPair = (2 until LENGTH).all { pin[it] == pin[it - 2] }
        val repeatsTriple = (3 until LENGTH).all { pin[it] == pin[it - 3] }
        val doubled = (0 until LENGTH step 2).all { pin[it] == pin[it + 1] }
        return repeatsPair || repeatsTriple || doubled
    }
}
