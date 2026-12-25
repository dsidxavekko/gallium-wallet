package app.gallium.wallet.feature.send

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.finish
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One row of the schedule: the transfer and the contact name of its recipient, if saved. */
data class ScheduledItem(val transfer: ScheduledTransfer, val name: String?)

/** Settings → Scheduled transfers: what is waiting on this network, soonest first. */
@HiltViewModel
class ScheduledViewModel @Inject constructor(
    private val scheduled: ScheduledTransfers,
    contactBook: ContactBook,
    rpc: ChainRpc,
) : ViewModel() {

    private val chainId = rpc.network.chainId

    /** Null until the file is read, so an empty schedule isn't flashed first. Other networks' transfers stay hidden. */
    val items: StateFlow<List<ScheduledItem>?> = flow {
        scheduled.awaitLoaded()
        emitAll(
            combine(scheduled.transfers, contactBook.contacts) { transfers, contacts ->
                transfers.filter { it.chainId == chainId }.map { t -> ScheduledItem(t, contacts.firstOrNull { it.address == t.to }?.name) }
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** "Cancel transfer": the reminder is dropped too (the app watches this list). Nothing was ever signed. */
    fun cancel(id: String) {
        viewModelScope.launch { savingOrNull { scheduled.remove(id) } }
    }

    /** "Skip this time" for a repeating one: it comes back at its next time. */
    fun skip(id: String) {
        viewModelScope.launch {
            savingOrNull {
                scheduled.get(id)?.let { scheduled.finish(it, UUID.randomUUID().toString(), System.currentTimeMillis(), ZoneId.systemDefault()) }
            }
        }
    }
}
