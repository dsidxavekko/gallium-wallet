package app.gallium.wallet.feature.send

/**
 * What a key on the amount pad does to the typed text: at most one ".", no more than [MAX_DECIMALS]
 * after it (people type ≤ 6, see `Asset`), no leading zeros, and a sane number of whole digits.
 * Text set another way ("Max", a QR code) is only ever shortened by backspace, never rejected here.
 */
internal object AmountKeys {
    const val MAX_DECIMALS = 6
    private const val MAX_WHOLE_DIGITS = 12

    fun type(text: String, key: Char): String {
        val dot = text.indexOf('.')
        return when {
            key == '.' -> when {
                dot >= 0 -> text
                text.isEmpty() -> "0."
                else -> "$text."
            }
            key !in '0'..'9' -> text
            dot >= 0 -> if (text.length - dot - 1 >= MAX_DECIMALS) text else text + key
            text == "0" -> key.toString()
            text.length >= MAX_WHOLE_DIGITS -> text
            else -> text + key
        }
    }

    fun backspace(text: String): String = text.dropLast(1)
}
