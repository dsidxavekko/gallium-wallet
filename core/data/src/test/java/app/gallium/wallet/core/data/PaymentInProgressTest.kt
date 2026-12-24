package app.gallium.wallet.core.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PaymentInProgressTest {

    @Test
    fun isBusyWhileAnyPaymentIsOnItsWay() = runTest {
        val send = MutableStateFlow(false)
        val swap = MutableStateFlow(false)
        val first = holdWhilePaying(send)
        val second = holdWhilePaying(swap)
        runCurrent()
        assertFalse(PaymentInProgress.busy.value)

        send.value = true
        swap.value = true
        runCurrent()
        assertTrue(PaymentInProgress.busy.value)
        send.value = false
        runCurrent()
        assertTrue(PaymentInProgress.busy.value)
        swap.value = false
        runCurrent()
        assertFalse(PaymentInProgress.busy.value)

        first.cancelAndJoin()
        second.cancelAndJoin()
    }

    @Test
    fun aScreenThatIsGoneHoldsNothing() = runTest {
        val job = holdWhilePaying(MutableStateFlow(true))
        runCurrent()
        assertTrue(PaymentInProgress.busy.value)

        job.cancelAndJoin()

        assertFalse(PaymentInProgress.busy.value)
    }
}
