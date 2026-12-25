package app.gallium.wallet.feature.split

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.PaymentRequest
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.BillShare
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SplitBill
import app.gallium.wallet.core.data.SplitBillChecker
import app.gallium.wallet.core.data.SplitBills
import app.gallium.wallet.core.data.add
import app.gallium.wallet.core.data.markPaid
import app.gallium.wallet.core.data.remove
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One friend on a bill: [name] is the contact's current name (or the one saved with the bill), [link] asks for their share. */
data class BillPerson(val share: BillShare, val name: String, val link: String)

/** A bill with everything its screens show. [mine] is the part nobody is asked for. */
data class BillView(val bill: SplitBill, val people: List<BillPerson>, val mine: TokenAmount)

internal fun billView(bill: SplitBill, contacts: List<Contact>, network: ArcNetwork, me: EvmAddress): BillView {
    val names = contacts.associate { it.address to it.name }
    val people = bill.shares.map { share ->
        BillPerson(share, names[share.person] ?: share.name, PaymentRequest.uri(network, me, bill.asset, share.amount))
    }
    val asked = bill.shares.fold(bill.asset.zero()) { sum, share -> sum + share.amount }
    // A damaged file could hold shares bigger than the bill: then there is simply no "my part" to show.
    val mine = if (asked <= bill.total) TokenAmount(bill.total.units - asked.units, bill.total.decimals) else bill.asset.zero()
    return BillView(bill, people, mine)
}

/** Bills of this network with their friends' names. Null until the file and the wallet address are read. */
private fun billViews(bills: SplitBills, contactBook: ContactBook, seedVault: SeedVault, network: ArcNetwork) = flow {
    bills.awaitLoaded()
    val me = withContext(Dispatchers.Default) { seedVault.address() } ?: return@flow
    emitAll(
        combine(bills.bills, contactBook.contacts) { all, contacts ->
            all.filter { it.chainId == network.chainId }.map { billView(it, contacts, network, me) }
        },
    )
}

/** Receive → Split a bill: every bill on this network, newest first. */
@HiltViewModel
class SplitListViewModel @Inject constructor(
    bills: SplitBills,
    contactBook: ContactBook,
    seedVault: SeedVault,
    network: ArcNetwork,
    private val checker: SplitBillChecker,
) : ViewModel() {

    val bills: StateFlow<List<BillView>?> =
        billViews(bills, contactBook, seedVault, network).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Called whenever the list comes to the front: someone may have paid meanwhile. */
    fun check() {
        viewModelScope.launch { checker.check() }
    }
}

data class SplitBillUiState(
    /** Null while loading, and after the bill was deleted. */
    val bill: BillView? = null,
    val loaded: Boolean = false,
    val networkName: String,
    val myAddress: EvmAddress? = null,
    /** False where the wallet can't see incoming payments: people are ticked off by hand. */
    val automatic: Boolean,
    val refreshing: Boolean = false,
)

/** One bill: who was asked for what, who has paid. */
@HiltViewModel
class SplitBillViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val bills: SplitBills,
    contactBook: ContactBook,
    private val seedVault: SeedVault,
    private val network: ArcNetwork,
    private val checker: SplitBillChecker,
) : ViewModel() {

    private val id: String = savedState.get<String>(ID_ARG).orEmpty()
    private val refreshing = MutableStateFlow(false)

    val state: StateFlow<SplitBillUiState> = flow {
        val me = withContext(Dispatchers.Default) { seedVault.address() }
        emitAll(
            combine(billViews(bills, contactBook, seedVault, network), refreshing) { views, busy ->
                SplitBillUiState(views.firstOrNull { it.bill.id == id }, loaded = true, network.name, me, checker.automatic, busy)
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SplitBillUiState(networkName = network.name, automatic = checker.automatic))

    /** Quietly, whenever the screen comes to the front. */
    fun check() {
        viewModelScope.launch { checker.check() }
    }

    /** Pull-to-refresh: asks the explorer right now and shows the indicator. */
    fun refresh() {
        if (refreshing.value) return
        refreshing.value = true
        viewModelScope.launch {
            try {
                checker.check(force = true)
            } finally {
                refreshing.value = false
            }
        }
    }

    fun markPaid(person: EvmAddress, paid: Boolean) {
        viewModelScope.launch { savingOrNull { bills.markPaid(id, person, paid) } }
    }

    fun delete() {
        viewModelScope.launch { savingOrNull { bills.remove(id) } }
    }

    companion object {
        const val ID_ARG = "id"
    }
}

/** Making a bill: amount → people (→ one friend's own amount) → saved. */
@HiltViewModel
class NewSplitViewModel @Inject constructor(
    private val bills: SplitBills,
    contactBook: ContactBook,
    private val network: ArcNetwork,
) : ViewModel() {

    private val _state = MutableStateFlow(NewSplitState())
    val state: StateFlow<NewSplitState> = _state.asStateFlow()

    init {
        viewModelScope.launch { contactBook.contacts.collect { contacts -> _state.update { NewSplit.contacts(it, contacts) } } }
    }

    fun onKey(key: Char) = _state.update { NewSplit.key(it, key) }
    fun onBackspace() = _state.update { NewSplit.backspace(it) }
    fun onAsset(asset: Asset) = _state.update { NewSplit.asset(it, asset) }
    fun onContinue() = _state.update { NewSplit.toPeople(it) }
    fun onToggle(person: EvmAddress) = _state.update { NewSplit.toggle(it, person) }
    fun onIncludeMe(include: Boolean) = _state.update { NewSplit.includeMe(it, include) }
    fun onTitle(text: String) = _state.update { NewSplit.title(it, text) }
    fun onEditShare(person: EvmAddress) = _state.update { NewSplit.editShare(it, person) }
    fun onConfirmShare() = _state.update { NewSplit.confirmShare(it) }
    fun onClearShare() = _state.update { NewSplit.clearShare(it) }

    /** False when there is no step to go back to: the screen closes. */
    fun onBack(): Boolean {
        val previous = NewSplit.back(_state.value) ?: return false
        _state.value = previous
        return true
    }

    /** Saves the bill and hands its id to [onCreated]. Nothing is sent anywhere: the requests are shared by the person. */
    fun onCreate(onCreated: (String) -> Unit) {
        val state = _state.value
        if (state.saving) return
        val bill = NewSplit.bill(state, UUID.randomUUID().toString(), network.chainId, System.currentTimeMillis()) ?: return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                if (savingOrNull { bills.add(bill) } != null) onCreated(bill.id)
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }
}
