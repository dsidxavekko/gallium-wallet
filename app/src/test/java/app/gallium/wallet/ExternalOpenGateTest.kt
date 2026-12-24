package app.gallium.wallet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalOpenGateTest {

    private val gate = ExternalOpenGate()

    @Test
    fun opensAtOnceWhenNothingIsBeingPaid() {
        assertTrue(gate.mayOpen(paying = false, screen = "home"))
    }

    @Test
    fun waitsOutThePaymentAndItsResult() {
        assertFalse(gate.mayOpen(paying = true, screen = "send"))
        // The result is on the screen that paid.
        assertFalse(gate.mayOpen(paying = false, screen = "send"))
        assertTrue(gate.mayOpen(paying = false, screen = "home"))
        assertTrue(gate.mayOpen(paying = false, screen = "send"))
    }

    @Test
    fun waitsUntilTheScreensAreThere() {
        assertFalse(gate.mayOpen(paying = false, screen = null))
    }
}
