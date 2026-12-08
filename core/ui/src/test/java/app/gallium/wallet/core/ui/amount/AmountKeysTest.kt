package app.gallium.wallet.core.ui.amount

import org.junit.Assert.assertEquals
import org.junit.Test

class AmountKeysTest {
    private fun typed(keys: String, start: String = ""): String = keys.fold(start) { text, key -> AmountKeys.type(text, key) }

    @Test
    fun `digits append`() = assertEquals("125", typed("125"))

    @Test
    fun `a leading zero is replaced by the next digit`() = assertEquals("7", typed("07"))

    @Test
    fun `point first becomes zero point`() = assertEquals("0.5", typed(".5"))

    @Test
    fun `only one point`() = assertEquals("1.25", typed("1..2.5"))

    @Test
    fun `zero point is kept`() = assertEquals("0.05", typed("0.05"))

    @Test
    fun `no more than six decimals`() = assertEquals("1.123456", typed("1.12345678"))

    @Test
    fun `whole part is capped`() = assertEquals("999999999999", typed("9999999999999"))

    @Test
    fun `other characters are ignored`() = assertEquals("12", typed("1a,-2"))

    @Test
    fun `a digit typed on text from Max with more decimals starts a new amount`() {
        // Before, the key was silently ignored and the pad looked broken.
        assertEquals("1", AmountKeys.type("0.123456789", '1'))
        assertEquals("7", AmountKeys.type("1.234567890123", '7'))
        assertEquals("0.", AmountKeys.type("1.000000000001", '.'))
        assertEquals("0.123456789", AmountKeys.type("0.123456789", 'x'))
    }

    @Test
    fun `backspace on text from Max cuts it to six decimals`() {
        assertEquals("1.234567", AmountKeys.backspace("1.234567890123"))
        assertEquals("1.23456", AmountKeys.backspace("1.234567"))
    }

    @Test
    fun `six decimals is the limit, not above it`() {
        assertEquals("1.123456", AmountKeys.type("1.123456", '9'))
        assertEquals("1.12345", AmountKeys.backspace("1.123456"))
    }

    @Test
    fun `backspace removes the last character`() {
        assertEquals("1.2", AmountKeys.backspace("1.25"))
        assertEquals("", AmountKeys.backspace(""))
    }
}
