package app.gallium.wallet.core.ui.pin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinBufferTest {

    @Test
    fun collectsDigitsUpToLength() {
        val buffer = PinBuffer(length = 6)
        "4829157".forEach(buffer::append)
        assertTrue(buffer.isFull)
        assertArrayEquals("482915".toCharArray(), buffer.copy())
    }

    @Test
    fun ignoresNonDigits() {
        val buffer = PinBuffer()
        "a1 2".forEach(buffer::append)
        assertArrayEquals("12".toCharArray(), buffer.copy())
    }

    @Test
    fun backspaceAndClear() {
        val buffer = PinBuffer()
        "123".forEach(buffer::append)
        buffer.backspace()
        assertArrayEquals("12".toCharArray(), buffer.copy())
        buffer.clear()
        assertEquals(0, buffer.size)
        assertFalse(buffer.isFull)
        buffer.backspace()
        assertEquals(0, buffer.size)
    }
}
