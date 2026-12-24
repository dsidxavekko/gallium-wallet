package app.gallium.wallet.core.data

/**
 * Digits typed so far, kept in a char array that is wiped on [clear] — never in a String,
 * which could linger in memory. Only the count is shown to the UI.
 */
class PinBuffer(val length: Int = 6) {
    private val digits = CharArray(length)

    var size: Int = 0
        private set

    val isFull: Boolean get() = size == length

    /** Adds a digit; ignored when full or not a digit. */
    fun append(digit: Char) {
        if (isFull || digit !in '0'..'9') return
        digits[size++] = digit
    }

    fun backspace() {
        if (size == 0) return
        digits[--size] = '\u0000'
    }

    /** A copy for the caller to use and wipe. */
    fun copy(): CharArray = digits.copyOf(size)

    fun clear() {
        digits.fill('\u0000')
        size = 0
    }
}
