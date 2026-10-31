package app.gallium.wallet.feature.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class LockFormattingTest {

    @Test
    fun waitIsShownAsMinutesAndSeconds() {
        assertEquals("0:30", formatWait(30))
        assertEquals("1:15", formatWait(75))
        assertEquals("60:00", formatWait(3600))
    }

    @Test
    fun partialSecondsRoundUp() {
        assertEquals(30, secondsCeil(30_000))
        assertEquals(30, secondsCeil(29_001))
        assertEquals(1, secondsCeil(1))
        assertEquals(0, secondsCeil(0))
    }
}
