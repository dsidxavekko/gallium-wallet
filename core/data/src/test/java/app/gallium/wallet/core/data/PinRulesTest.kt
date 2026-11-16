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
        listOf("482915", "135790", "829461", "573920", "718204").forEach {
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

    @Test
    fun datesInAnyCommonOrderAreWeak() {
        listOf(
            "311290", // DDMMYY
            "122590", // MMDDYY
            "901231", // YYMMDD
            "121990", // MMYYYY
            "199012", // YYYYMM
            "290200", // 29 February: the two-digit year might be a leap year
            "010101",
        ).forEach { assertTrue(it, weak(it)) }
    }

    @Test
    fun numbersThatAreNotDatesAreNotWeak() {
        listOf(
            "321290", // day 32
            "311390", // month 13
            "300290", // 30 February
            "301890", // month 18, day 90
            "881990", // YYMMDD month 19
            "781905", // month 19 in every reading, and 7819 is not a year
        ).forEach { assertFalse(it, weak(it)) }
    }
}
