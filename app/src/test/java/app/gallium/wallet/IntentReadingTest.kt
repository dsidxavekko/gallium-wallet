package app.gallium.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntentReadingTest {

    @Test
    fun aValueIsPassedThrough() {
        assertEquals("ethereum:0x1", IntentReading.guarded { "ethereum:0x1" })
    }

    @Test
    fun aMalformedParcelBecomesNothingInsteadOfACrash() {
        assertNull(IntentReading.guarded<String> { throw IllegalStateException("bad parcel") })
    }

    @Test
    fun aMissingIntentReadsAsNothing() {
        assertNull(IntentReading.action(null))
        assertNull(IntentReading.data(null))
        assertNull(IntentReading.stringExtra(null, "x"))
    }
}
