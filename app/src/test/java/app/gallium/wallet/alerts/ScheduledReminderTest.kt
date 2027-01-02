package app.gallium.wallet.alerts

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledReminderTest {

    private val transfer = ScheduledTransfer(
        "plan-1", 5042002, Asset.USDC, EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8"), Asset.USDC.parse("5")!!, 1_000,
    )
    private val shown = mutableListOf<ScheduledTransfer>()

    private fun store(get: () -> ScheduledTransfer?) = object : ScheduledTransfers {
        override val transfers: StateFlow<List<ScheduledTransfer>> = MutableStateFlow(emptyList())
        override suspend fun awaitLoaded() = Unit
        override suspend fun get(id: String) = get()
        override suspend fun add(transfer: ScheduledTransfer) = error("unused")
        override suspend fun remove(id: String) = error("unused")
    }

    private fun run(store: ScheduledTransfers, hasWallet: Boolean = true) = runBlocking {
        remind("plan-1", store, chainId = 5042002, hasWallet = { hasWallet }, show = { shown.add(it) })
    }

    @Test
    fun aDueTransferIsShown() {
        assertTrue(run(store { transfer }))
        assertEquals(listOf(transfer), shown)
    }

    @Test
    fun aCancelledTransferIsDone() {
        assertTrue(run(store { null }))
    }

    @Test
    fun aFileThatCannotBeReadKeepsTheReminder() {
        assertFalse(run(store { throw IOException("no key") }))
    }

    @Test
    fun aWalletThatIsNotRestoredYetKeepsTheReminder() {
        assertFalse(run(store { transfer }, hasWallet = false))
        assertEquals(emptyList<ScheduledTransfer>(), shown)
    }
}
