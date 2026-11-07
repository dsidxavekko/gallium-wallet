package app.gallium.wallet.feature.send

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CountdownTest {

    @Test
    fun countsDownFromFiveThenSends() = runTest {
        val ticks = mutableListOf<Int>()
        var sent = false
        Countdown(this).start(ticks::add) { sent = true }
        runCurrent()
        assertEquals(listOf(5), ticks)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf(5, 4, 3, 2, 1), ticks)
        assertFalse(sent)
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(sent)
    }

    @Test
    fun cancelInTimeSendsNothing() = runTest {
        var sent = false
        val countdown = Countdown(this)
        countdown.start({}) { sent = true }
        advanceTimeBy(4_900)
        assertTrue(countdown.cancel())
        advanceTimeBy(10_000)
        runCurrent()
        assertFalse(sent)
    }

    @Test
    fun cancelAfterTheCountRanOutChangesNothing() = runTest {
        var finished = false
        val countdown = Countdown(this)
        countdown.start({}) {
            // The send itself takes a while; cancelling now must not stop it.
            kotlinx.coroutines.delay(3_000)
            finished = true
        }
        advanceTimeBy(5_100)
        assertFalse(countdown.cancel())
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(finished)
    }

    @Test
    fun cancelWithoutACountIsHarmless() = runTest {
        assertFalse(Countdown(this).cancel())
    }

    @Test
    fun startingAgainReplacesTheOldCount() = runTest {
        val sent = mutableListOf<String>()
        val countdown = Countdown(this)
        countdown.start({}) { sent += "first" }
        advanceTimeBy(2_000)
        countdown.start({}) { sent += "second" }
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(listOf("second"), sent)
    }
}
