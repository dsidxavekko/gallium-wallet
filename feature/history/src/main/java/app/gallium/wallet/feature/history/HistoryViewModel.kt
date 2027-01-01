package app.gallium.wallet.feature.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.HistoryLookAlikes
import app.gallium.wallet.core.chain.LookAlike
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.CallExplainApi
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.PaymentNote
import app.gallium.wallet.core.chain.ForeignText
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.chain.ReportReason
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import app.gallium.wallet.core.crypto.NoteReader
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.PaymentNotes
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.receipt.Receipt
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** History as shown: [names] are contact names over explorer names; [contacts] marks who is already saved. */
data class HistoryUiState(
    val items: List<Activity>? = null,
    val names: Map<EvmAddress, String> = emptyMap(),
    val contacts: Set<EvmAddress> = emptySet(),
    val refreshing: Boolean = false,
    val problem: ActivityState.Problem? = null,
    /** The network's explorer can't be queried: there is no history to show, which is not the same as none yet. */
    val unavailable: Boolean = false,
    /** Entries from an address that imitates one the person knows (address poisoning), by [Activity.id]. */
    val lookAlikes: Map<String, LookAlike> = emptyMap(),
    /** Whether "Show older" has anything to show. */
    val older: ActivityState.Older = ActivityState.Older.Unknown,
)

/** "Save as a file": reading the whole history can take a while. */
enum class ExportState {
    None,
    Working,

    /** The whole history is in the file. */
    Saved,

    /** The file is there, but the oldest payments could not be read. */
    SavedPart,
    Failed,
}

internal fun historyState(activity: ActivityState, contacts: Map<EvmAddress, String>) = HistoryUiState(
    items = activity.items,
    lookAlikes = activity.items?.let { HistoryLookAlikes.find(it, activity.owner, contacts, activity.recipients) }.orEmpty(),
    names = activity.names + contacts,
    contacts = contacts.keys,
    refreshing = activity.refreshing,
    problem = activity.problem,
    unavailable = activity.unavailable,
    older = activity.older,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: ActivityRepository,
    private val contactBook: ContactBook,
) : ViewModel() {

    val state: StateFlow<HistoryUiState> = combine(repository.state, contactBook.contacts) { activity, contacts ->
        historyState(activity, contacts.associate { it.address to it.name })
    }.flowOn(Dispatchers.Default).stateIn(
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

    /** "Show older": the next page of the explorer. */
    fun loadOlder() {
        viewModelScope.launch { repository.loadOlder() }
    }

    private val _export = MutableStateFlow(ExportState.None)
    val export: StateFlow<ExportState> = _export.asStateFlow()

    fun closeExport() {
        if (_export.value != ExportState.Working) _export.value = ExportState.None
    }

    /** Reads the history to its beginning and hands it to [write], which puts it in the file the person picked. */
    fun exportTo(write: (ByteArray) -> Unit) {
        if (_export.value == ExportState.Working) return
        _export.value = ExportState.Working
        viewModelScope.launch {
            _export.value = try {
                val whole = repository.loadAll()
                val history = repository.state.value
                val items = checkNotNull(history.items) { "No history" }
                val names = history.names + contactBook.contacts.value.associate { it.address to it.name }
                withContext(Dispatchers.IO) { write(HistoryCsv.build(items, names, ZoneId.systemDefault()).encodeToByteArray()) }
                if (whole) ExportState.Saved else ExportState.SavedPart
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ExportState.Failed
            }
        }
    }

    /** Pull-to-refresh: always asks the explorer, and shows the indicator. */
    fun pullToRefresh() {
        viewModelScope.launch {
            _manual.value = true
            try {
                repository.refresh(force = true)
            } finally {
                // Also when the refresh fails or is cancelled: the pull indicator must not stay on.
                _manual.value = false
            }
        }
    }
}

/** What the details show about a payment note. */
sealed interface NoteUi {
    /** This payment had no note. */
    data object None : NoteUi

    /** The note, readable. [warned] is set when it holds a link or an address that the person chose to look at anyway. */
    data class Text(val text: String, val warned: Boolean = false) : NoteUi

    /** A note came with this payment and is still sealed: a tap with PIN or fingerprint opens it. */
    data object Locked : NoteUi

    /** It couldn't be opened: not written for this wallet, or damaged. */
    data object Unreadable : NoteUi

    /**
     * It was opened but isn't shown: it holds a link or an address (the usual tools of a scam message), or nothing readable.
     * With [canReveal] the person can still look at the text, with a warning.
     */
    data class Hidden(val canReveal: Boolean) : NoteUi

    /** This wallet sent a note, but its text isn't on this device (the app was reinstalled): it can't be read again. */
    data object NotKept : NoteUi
}

/** What the details show about a plain-words explanation of a contract call, written by the app's server. */
sealed interface ExplainUi {
    /** Not offered: not a contract call of the wallet's own, or the build has no server. */
    data object None : ExplainUi

    /** The "Explain this" button. Nothing is sent before the person taps it. */
    data object Offered : ExplainUi

    /** The server is reading the transaction. */
    data object Loading : ExplainUi

    /** The explanation, already cleaned of links by the API. It is machine-written and can be wrong. */
    data class Explained(val text: String) : ExplainUi

    /** The server couldn't explain it; the person may try again. */
    data object Failed : ExplainUi
}

/** What the details show about reporting the other side of a payment to the app's publisher. */
sealed interface ReportUi {
    /** Not offered: not a payment, the wallet's own address, one of Circle's token contracts, or the build has no server. */
    data object None : ReportUi

    /** The "Report this address" button. Nothing is sent before the person taps it and confirms the dialog. */
    data object Offered : ReportUi

    /** The report is on its way. */
    data object Sending : ReportUi

    /** The server took the report; the button is gone for this address while the screen lives. */
    data object Done : ReportUi

    /** The report didn't go out; a retry sends it again with the same [reason] the person chose. */
    data class Failed(val reason: ReportReason) : ReportUi
}

/** Whether the details' activity is known: see [ActivityDetailsViewModel.lookup]. */
enum class DetailsLookup { Loading, Found, Gone }

/** One activity in detail, with "Save as contact" for the people (not contracts) involved. */
@HiltViewModel
class ActivityDetailsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    repository: ActivityRepository,
    private val contactBook: ContactBook,
    network: ArcNetwork,
    seedVault: SeedVault,
    private val noteReader: NoteReader,
    private val paymentNotes: PaymentNotes,
    private val rpc: ChainRpc,
    private val callExplain: CallExplainApi,
    private val inbox: InboxApi,
) : ViewModel() {

    private val hash: String? = savedState.get<String>(HASH_ARG)

    val activity: Activity? = hash?.let(repository::find)

    /**
     * When [activity] was not in memory (the app's process was ended while the details were open, and the screen came
     * back without the history): the history is read again (its saved copy first), then the screen is opened afresh
     * ([DetailsLookup.Found]) or closed ([DetailsLookup.Gone]) instead of staying blank.
     */
    private val _lookup = MutableStateFlow(if (activity != null) DetailsLookup.Found else DetailsLookup.Loading)
    val lookup: StateFlow<DetailsLookup> = _lookup.asStateFlow()

    init {
        if (activity == null) {
            viewModelScope.launch {
                if (hash != null) {
                    try {
                        repository.refresh()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Nothing to show then; the screen closes.
                    }
                }
                _lookup.value = if (hash != null && repository.find(hash) != null) DetailsLookup.Found else DetailsLookup.Gone
            }
        }
    }

    /** The text just opened (shown even if keeping it on the device failed) and whether opening failed. */
    private val opened = MutableStateFlow<String?>(null)
    private val openFailed = MutableStateFlow(false)

    /** The person chose to see a note that holds a link or an address. */
    private val revealed = MutableStateFlow(false)

    /**
     * The note of a received token transfer (EURC / USYC). The explorer's list of the wallet's transactions only holds the
     * ones the wallet is a direct party to, and a token transfer to it goes through the token's contract, so the call data
     * is read from the chain when the details open.
     */
    private val fetched = MutableStateFlow<String?>(null)

    init {
        val item = activity
        val received = item?.kind as? Activity.Kind.Received
        if (item != null && item.note == null && received != null && received.money.asset.let { it != null && it != Asset.USDC }) {
            viewModelScope.launch {
                val data = try {
                    rpc.signedTransaction(item.hash)?.data
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: repository.sentCallData(item.hash, received.from)
                val hex = data?.let(PaymentNote::inCallData)?.let(Hex::encode) ?: return@launch
                fetched.value = hex
                // Kept: in a few days no node will show this transaction any more.
                repository.keepNote(item.hash, hex)
            }
        }
    }

    private fun noteHex(): String? = activity?.note ?: fetched.value

    /** The payment's note: what was kept on the device, or sealed until the person approves with PIN or fingerprint. */
    val note: StateFlow<NoteUi> = combine(paymentNotes.notes, opened, openFailed, fetched, revealed) { kept, text, failed, fetchedNote, reveal ->
        val item = activity ?: return@combine NoteUi.None
        val payload = item.note ?: fetchedNote ?: return@combine NoteUi.None
        val known = text ?: kept[item.hash]
        when {
            known != null -> {
                val shown = ForeignText.cleanKeepingLinks(known, NoteCipher.MAX_CHARS * 2)
                when {
                    shown == null -> NoteUi.Hidden(canReveal = false)
                    !ForeignText.hasLinkOrAddress(shown) -> NoteUi.Text(shown)
                    reveal -> NoteUi.Text(shown, warned = true)
                    else -> NoteUi.Hidden(canReveal = true)
                }
            }
            failed -> NoteUi.Unreadable
            item.kind is Activity.Kind.Sent -> NoteUi.NotKept
            payload.isNotEmpty() -> NoteUi.Locked
            else -> NoteUi.None
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NoteUi.None)

    /** PIN / fingerprint approval that opens a received note. The phrase is used for this one reading and dropped. */
    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        val item = activity ?: return@SigningApproval
        val payload = noteHex()?.let { runCatching { Hex.decode(it) }.getOrNull() } ?: return@SigningApproval
        // Key derivation from the phrase is work for a background thread, not the main one.
        val text = withContext(Dispatchers.Default) { noteReader.read(phrase, payload) }
        if (text == null) {
            openFailed.value = true
            return@SigningApproval
        }
        opened.value = text
        // So it won't ask again. If the file can't be written the text is still shown now.
        savingOrNull { paymentNotes.save(item.hash, text) }
    }

    /** Shows a note that was hidden for holding a link or an address. Only until the details close. */
    fun revealNote() {
        revealed.value = true
    }

    override fun onCleared() = approval.clear()

    /** What "Share receipt" shows: a finished payment in Circle's money, never one with a look-alike address. */
    fun receipt(state: HistoryUiState): Receipt? {
        val item = activity ?: return null
        val sent = item.kind is Activity.Kind.Sent
        if (item.failed || !(sent || item.kind is Activity.Kind.Received) || item.id in state.lookAlikes) return null
        // Nobody on Arc sent it: there is no person to name.
        if (item.fromCircle) return null
        val money = moneyOf(item) ?: return null
        return Receipt(
            asset = money.asset ?: return null,
            amount = money.amount ?: return null,
            sent = sent,
            person = item.counterparty,
            name = state.names[item.counterparty].takeIf { item.counterparty in state.contacts },
            timestamp = item.timestamp,
            network = networkName,
            explorerUrl = explorerUrl ?: return null,
        )
    }

    private val networkName = network.name

    val explorerUrl: String? = activity?.let { "${network.explorerUrl}/tx/${it.hash}" }

    private val chainId = network.chainId

    /** Explanations by transaction hash, kept while the screen lives so a second look doesn't ask the server again. */
    private val explanations = MutableStateFlow<Map<String, ExplainUi>>(emptyMap())

    /** Only contract calls the wallet itself made (a permission given or removed, any other call), and only with a server. */
    private val explainable: Boolean = activity?.let { canExplain(it, callExplain.isAvailable) } == true

    val explanation: StateFlow<ExplainUi> = explanations.map { stateOf(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, stateOf(explanations.value))

    private fun stateOf(known: Map<String, ExplainUi>): ExplainUi {
        val item = activity ?: return ExplainUi.None
        if (!explainable) return ExplainUi.None
        return known[item.hash] ?: ExplainUi.Offered
    }

    /** Sends the transaction's hash to the server, only on the person's tap. A known explanation is not asked for again. */
    fun explain() {
        val item = activity ?: return
        if (!explainable) return
        when (explanations.value[item.hash]) {
            ExplainUi.Loading, is ExplainUi.Explained -> return
            else -> Unit
        }
        explanations.update { it + (item.hash to ExplainUi.Loading) }
        viewModelScope.launch {
            val result = try {
                ExplainUi.Explained(callExplain.explain(item.hash, chainId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // ChainException is the expected failure; anything else from the network is treated the same.
                ExplainUi.Failed
            }
            explanations.update { it + (item.hash to result) }
        }
    }

    /** The address that may be reported: the other side of a payment, never the wallet itself or a Circle token contract. */
    private val reportable: EvmAddress? = activity?.let { reportTarget(it, repository.state.value.owner, network, inbox.isAvailable) }

    /** Report states by address, kept while the screen lives: a reported address isn't offered again. */
    private val reports = MutableStateFlow<Map<EvmAddress, ReportUi>>(emptyMap())

    val report: StateFlow<ReportUi> = reports.map { reportStateOf(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, reportStateOf(reports.value))

    private fun reportStateOf(known: Map<EvmAddress, ReportUi>): ReportUi {
        val address = reportable ?: return ReportUi.None
        return known[address] ?: ReportUi.Offered
    }

    /**
     * Sends the counterparty's address, the chain ID and [reason]: called only after the person confirmed the dialog
     * (or tapped "Try again" after a failure). Nothing else goes with it.
     */
    fun reportAddress(reason: ReportReason) {
        val address = reportable ?: return
        when (reports.value[address]) {
            ReportUi.Sending, ReportUi.Done -> return
            else -> Unit
        }
        reports.update { it + (address to ReportUi.Sending) }
        viewModelScope.launch {
            val result = try {
                inbox.reportAddress(address, chainId, reason)
                ReportUi.Done
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReportUi.Failed(reason)
            }
            reports.update { it + (address to result) }
        }
    }

    // Starts from what is already in memory: the header's names are right in the very first frame,
    // so the row's title flies into place without changing on the way.
    val state: StateFlow<HistoryUiState> = combine(repository.state, contactBook.contacts) { activity, contacts ->
        historyState(activity, contacts.associate { it.address to it.name })
    }.flowOn(Dispatchers.Default).stateIn(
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

        /**
         * The address a person may report for [activity]: whoever paid the wallet or was paid by it (also for unknown
         * tokens), when the server is there. Never the wallet's own address ([owner]; unknown → nothing offered) and
         * never one of Circle's official token contracts on [network].
         */
        internal fun reportTarget(activity: Activity, owner: EvmAddress?, network: ArcNetwork, available: Boolean): EvmAddress? {
            if (!available || owner == null) return null
            val address = when (val kind = activity.kind) {
                is Activity.Kind.Sent -> kind.to
                is Activity.Kind.Received -> kind.from
                is Activity.Kind.Approved, is Activity.Kind.Revoked, is Activity.Kind.Called, is Activity.Kind.Created, is Activity.Kind.Taken -> return null
            }
            if (address == owner || address == Activity.NO_CONTRACT || network.assetOf(address) != null) return null
            return address
        }

        /** A contract call sent by the wallet itself ([Activity.fee] is set only for those), when the server is there. */
        internal fun canExplain(activity: Activity, available: Boolean): Boolean {
            if (!available || activity.fee == null) return false
            return when (activity.kind) {
                is Activity.Kind.Called, is Activity.Kind.Approved, is Activity.Kind.Revoked -> true
                is Activity.Kind.Sent, is Activity.Kind.Received, is Activity.Kind.Taken, is Activity.Kind.Created -> false
            }
        }
    }
}
