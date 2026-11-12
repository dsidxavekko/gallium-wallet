package app.gallium.wallet.feature.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.SaveContact
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** History as shown: [names] are contact names over explorer names; [contacts] marks who is already saved. */
data class HistoryUiState(
    val items: List<Activity>? = null,
    val names: Map<EvmAddress, String> = emptyMap(),
    val contacts: Set<EvmAddress> = emptySet(),
    val refreshing: Boolean = false,
    val problem: ActivityState.Problem? = null,
    /** The network's explorer can't be queried: there is no history to show, which is not the same as none yet. */
    val unavailable: Boolean = false,
)

internal fun historyState(activity: ActivityState, contacts: Map<EvmAddress, String>) = HistoryUiState(
    items = activity.items,
    names = activity.names + contacts,
    contacts = contacts.keys,
    refreshing = activity.refreshing,
    problem = activity.problem,
    unavailable = activity.unavailable,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: ActivityRepository,
    contactBook: ContactBook,
) : ViewModel() {

    val state: StateFlow<HistoryUiState> = combine(repository.state, contactBook.contacts) { activity, contacts ->
        historyState(activity, contacts.associate { it.address to it.name })
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // The cached list right away: no placeholder flash when it is already in memory.
        historyState(repository.state.value, contactBook.contacts.value.associate { it.address to it.name }),
    )

    private val _manual = MutableStateFlow(false)
    val manualRefresh: StateFlow<Boolean> = _manual.asStateFlow()

    /** Silent; called when the screen shows. */
    fun refresh() {
        viewModelScope.launch { repository.refresh() }
    }

    /** Pull-to-refresh: always asks the explorer, and shows the indicator. */
    fun pullToRefresh() {
        viewModelScope.launch {
            _manual.value = true
            repository.refresh(force = true)
            _manual.value = false
        }
    }
}

/** One activity in detail, with "Save as contact" for the people (not contracts) involved. */
@HiltViewModel
class ActivityDetailsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    repository: ActivityRepository,
    private val contactBook: ContactBook,
    network: ArcNetwork,
) : ViewModel() {

    val activity: Activity? = savedState.get<String>(HASH_ARG)?.let(repository::find)

    val explorerUrl: String? = activity?.let { "${network.explorerUrl}/tx/${it.hash}" }

    // Starts from what is already in memory: the header's names are right in the very first frame,
    // so the row's title flies into place without changing on the way.
    val state: StateFlow<HistoryUiState> = combine(repository.state, contactBook.contacts) { activity, contacts ->
        historyState(activity, contacts.associate { it.address to it.name })
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        historyState(repository.state.value, contactBook.contacts.value.associate { it.address to it.name }),
    )

    private val _saveProblem = MutableStateFlow<SaveContact?>(null)
    val saveProblem: StateFlow<SaveContact?> = _saveProblem.asStateFlow()

    private val _saved = MutableStateFlow(false)

    /** True after a successful save, so the dialog can close. */
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    fun saveContact(name: String) {
        val address = activity?.counterparty ?: return
        viewModelScope.launch {
            val result = savingOrNull { contactBook.save(name, address) } ?: return@launch
            _saveProblem.value = result.takeIf { it != SaveContact.Saved }
            _saved.value = result == SaveContact.Saved
        }
    }

    fun clearSaveState() {
        _saveProblem.value = null
        _saved.value = false
    }

    companion object {
        const val HASH_ARG = "hash"
    }
}
