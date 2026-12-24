package app.gallium.wallet.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyGateTest {
    private val gate = ReplyGate()
    private var replies = 0
    private var errors = 0

    @Test
    fun aReplyToAScreenThatIsGoneIsDropped() {
        gate.close()
        gate.deliver(onError = { errors++ }) { replies++ }
        assertEquals(0, replies)
        assertEquals(0, errors)
    }

    @Test
    fun aReplyThatCannotBeActedOnIsAnErrorNotACrash() {
        gate.deliver(onError = { errors++ }) { error("Attempting to launch an unregistered ActivityResultLauncher") }
        assertEquals(1, errors)
    }
}
