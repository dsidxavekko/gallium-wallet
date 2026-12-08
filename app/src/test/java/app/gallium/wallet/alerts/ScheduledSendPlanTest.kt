package app.gallium.wallet.alerts

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ScheduledTransfer
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledSendPlanTest {

    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private fun transfer(id: String, at: Long) = ScheduledTransfer(id, 5042002, Asset.USDC, to, TokenAmount(BigInteger.TEN.pow(18), 18), at)

    private val now = 10_000L

    @Test
    fun aNewTransferIsQueued() {
        val a = transfer("a", at = 20_000)
        val step = ScheduledSendPlan.next(known = emptySet(), current = listOf(a), now = now)
        assertEquals(listOf(a), step.enqueue)
        assertEquals(emptySet<String>(), step.cancel)
    }

    @Test
    fun aTransferThatWasAlreadyKnownIsLeftAlone() {
        val a = transfer("a", at = 20_000)
        val step = ScheduledSendPlan.next(known = setOf("a"), current = listOf(a), now = now)
        assertEquals(emptyList<ScheduledTransfer>(), step.enqueue)
    }

    @Test
    fun aRemovedTransferHasItsReminderCancelled() {
        val b = transfer("b", at = 30_000)
        val step = ScheduledSendPlan.next(known = setOf("a", "b"), current = listOf(b), now = now)
        assertEquals(setOf("a"), step.cancel)
        assertEquals(emptyList<ScheduledTransfer>(), step.enqueue)
    }

    @Test
    fun afterTheAppStartsOnlyFutureTransfersAreMadeSureOf() {
        val future = transfer("future", at = 20_000)
        val due = transfer("due", at = 5_000)
        val step = ScheduledSendPlan.next(known = null, current = listOf(due, future), now = now)
        // The due one had its reminder already: queueing it again would announce it twice.
        assertEquals(listOf(future), step.enqueue)
        assertEquals(emptySet<String>(), step.cancel)
    }

    @Test
    fun aTransferAddedOnceTheAppIsRunningIsQueuedEvenIfItIsDueAlready() {
        val soon = transfer("soon", at = now)
        val step = ScheduledSendPlan.next(known = emptySet(), current = listOf(soon), now = now)
        assertEquals(listOf(soon), step.enqueue)
    }

    @Test
    fun onlyDueTransfersOfThisNetworkAreRunAgain() {
        val due = transfer("due", at = 5_000)
        val later = transfer("later", at = 20_000)
        val otherNetwork = ScheduledTransfer("other", 5042, Asset.USDC, to, TokenAmount(BigInteger.TEN.pow(18), 18), 5_000)
        assertEquals(listOf(due), ScheduledSendPlan.due(listOf(due, later, otherNetwork), now, chainId = 5042002))
    }
}
