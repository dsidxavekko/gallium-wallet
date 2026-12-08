package app.gallium.wallet.core.ui.amount

/**
 * What a key on the amount pad does to the typed text: at most one ".", no more than [MAX_DECIMALS]
 * after it (people type ≤ 6, see `Asset`), no leading zeros, and a sane number of whole digits.
 *
 * Text set another way ("Max", a QR code) can carry more decimals than a person types. A digit or "." typed on such
 * text starts a new amount (nothing could be added to it, and silently ignoring the key would look broken); backspace
 * cuts it to [MAX_DECIMALS] decimals, so it becomes a number the pad can edit.
 */
object AmountKeys {
    const val MAX_DECIMALS = 6
    private const val MAX_WHOLE_DIGITS = 12

    fun type(text: String, key: Char): String {
        if (key != '.' && key !in '0'..'9') return text
        val current = if (tooPrecise(text)) "" else text
        val dot = current.indexOf('.')
        return when {
            key == '.' -> when {
                dot >= 0 -> current
                current.isEmpty() -> "0."
                else -> "$current."
            }
            dot >= 0 -> if (current.length - dot - 1 >= MAX_DECIMALS) current else current + key
            current == "0" -> key.toString()
            current.length >= MAX_WHOLE_DIGITS -> current
            else -> current + key
        }
    }

    fun backspace(text: String): String =
        if (tooPrecise(text)) text.substring(0, text.indexOf('.') + 1 + MAX_DECIMALS) else text.dropLast(1)

    private fun tooPrecise(text: String): Boolean {
        val dot = text.indexOf('.')
        return dot >= 0 && text.length - dot - 1 > MAX_DECIMALS
    }
}
