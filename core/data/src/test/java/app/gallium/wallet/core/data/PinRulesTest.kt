package app.gallium.wallet.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinRulesTest {

    private fun wellFormed(pin: String) = PinRules.isWellFormed(pin.toCharArray())
    private fun weak(pin: String) = PinRules.isWeak(pin.toCharArray())

    @Test
    fun onlySixDigitsAreWellFormed() {
        assertTrue(wellFormed("482915"))
        assertFalse(wellFormed("48291"))
        assertFalse(wellFormed("4829150"))
        assertFalse(wellFormed("48291a"))
        assertFalse(wellFormed(""))
        assertFalse(wellFormed("４８２９１５")) // full-width digits
    }

    @Test
    fun repeatedAndStraightRunsAreWeak() {
        listOf("000000", "111111", "999999", "123456", "234567", "456789", "654321", "987654").forEach {
            assertTrue(it, weak(it))
        }
    }

    @Test
    fun ordinaryPinsAreNotWeak() {
        listOf("482915", "135790", "890123", "112234", "121213").forEach {
            assertFalse(it, weak(it))
        }
    }

    @Test
    fun repeatedPairsTriplesAndDoubledDigitsAreWeak() {
        listOf("121212", "909090", "123123", "580580", "112233", "998877", "001100").forEach {
            assertTrue(it, weak(it))
        }
    }

    @Test
    fun malformedPinIsWeak() {
        assertTrue(weak("12"))
    }
}
