package app.gallium.wallet.alerts

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowScheduledTest {

    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val transfer = ScheduledTransfer("a", 5042002, Asset.USDC, to, TokenAmount(BigInteger.TEN.pow(18), 18), 20_000)

    /** Empty until the file has been read, as the file store is. */
    private val store = object : ScheduledTransfers {
        override val transfers = MutableStateFlow(emptyList<ScheduledTransfer>())

        override suspend fun awaitLoaded() {
            transfers.value = listOf(transfer)
        }

        override suspend fun get(id: String): ScheduledTransfer? = null

        override suspend fun add(transfer: ScheduledTransfer) = Unit

        override suspend fun remove(id: String) = Unit
    }

    @Test
    fun theListIsTakenOnlyOnceItHasBeenReadAndThenOnEveryChange() = runBlocking {
        val calls = Channel<Pair<Set<String>?, List<String>>>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Unconfined) {
            followScheduled(store) { known, list -> calls.send(known to list.map { it.id }) }
        }
        // Never the empty list from before the file was read: it would look like "everything was cancelled".
        assertEquals(null to listOf("a"), withTimeout(5_000) { calls.receive() })

        store.transfers.value = emptyList()
        assertEquals(setOf("a") to emptyList<String>(), withTimeout(5_000) { calls.receive() })
        job.cancel()
    }
}
