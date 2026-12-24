package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ActivityCodec
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.HistoryBuilder
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlikes
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * History for Home and the History screen. [items] is null until the cache or the explorer answers.
 * [names] are explorer names of contracts (apps given a permission, contracts used).
 */
data class ActivityState(
    val items: List<Activity>? = null,
    val names: Map<EvmAddress, String> = emptyMap(),
    val refreshing: Boolean = false,
    val problem: Problem? = null,
    /** The network's explorer can't be queried, so there is no history to show (not "no activity yet"). */
    val unavailable: Boolean = false,
    /** The wallet's own address, once a load has found it (to spot look-alikes of it). */
    val owner: EvmAddress? = null,
    /** Addresses the wallet has sent to, oldest first: kept when newer entries have pushed the payment out of [items]. */
    val recipients: Set<EvmAddress> = emptySet(),
) {
    /** What history says about which addresses the person knows, for the look-alike check. */
    fun knownFromHistory(): List<KnownAddress> =
        recipients.map { KnownAddress(it, KnownAddress.Source.SentTo) } + LookAlikes.fromHistory(items.orEmpty())

    enum class Problem {
        /** No connection: the cached list is shown. */
        Offline,

        /** The explorer asked us to slow down (HTTP 429): the cached list is shown. */
        Busy,
    }
}

/**
 * Loads history from the explorer (token transfers, transactions, and the wallet's own transactions, which spam sent to
 * the wallet can't push out) and keeps the last [CACHE_SIZE] items in an encrypted file, so the list shows instantly and
 * offline (the real wallet only: the decoy's list stays in memory). The file also keeps up to [MAX_RECIPIENTS] addresses
 * sent to, and the notes of received tokens. Automatic refreshes run
 * at most every [MIN_INTERVAL_MS]; the explorer allows only a few requests per minute per phone.
 */
class ActivityRepository(
    private val seedVault: SeedVault,
    private val explorer: ExplorerApi,
    private val network: ArcNetwork,
    private val cacheFileOf: () -> File,
    private val sealer: Sealer,
    private val now: () -> Long,
    private val io: CoroutineDispatcher,
    private val profile: StateFlow<WalletProfile> = NoProfile,
) {
    constructor(
        seedVault: SeedVault,
        explorer: ExplorerApi,
        network: ArcNetwork,
        cacheFile: File,
        sealer: Sealer,
        now: () -> Long,
        io: CoroutineDispatcher,
    ) : this(seedVault, explorer, network, { cacheFile }, sealer, now, io)

    private val mutex = Mutex()
    private val _state = MutableStateFlow(ActivityState())
    val state: StateFlow<ActivityState> = _state.asStateFlow()
    private var lastLoad = 0L
    private var cacheRead = false

    /** Sealed notes of received tokens by transaction hash, oldest first: a node stops serving them after some days. */
    private val notes = LinkedHashMap<String, String>()

    /** Counts [invalidate] calls, so one that arrives while the explorer is answering isn't lost. */
    private val invalidations = AtomicInteger()

    /** The wallet whose history is in [_state] now; the cache file and key are resolved for the active wallet. */
    private var loadedFor: WalletProfile? = null

    init {
        backgroundScope(io).launch {
            profile.collect {
                // The other wallet's history disappears at once; the next refresh reads the new wallet's cache.
                if (it != loadedFor) _state.value = ActivityState()
                mutex.withLock { sync() }
            }
        }
    }

    /** Under [mutex]: forgets everything when the active wallet changed, so the next load starts from its own cache. */
    private fun sync() {
        val active = profile.value
        if (loadedFor == active) return
        _state.value = ActivityState()
        lastLoad = 0
        cacheRead = false
        notes.clear()
        loadedFor = active
    }

    /** The entry with this [Activity.id]. */
    fun find(id: String): Activity? = _state.value.items?.firstOrNull { it.id == id }

    /** Keeps the sealed note (0x-hex) read from the chain for a received token. */
    suspend fun keepNote(hash: String, note: String) {
        mutex.withLock {
            sync()
            val items = _state.value.items ?: return
            notes.remove(hash)
            notes[hash] = note
            while (notes.size > MAX_NOTES) notes.remove(notes.keys.first())
            val updated = withNotes(items)
            _state.update { it.copy(items = updated) }
            writeCache(updated, _state.value.names, _state.value.recipients)
        }
    }

    /**
     * The call data of a transaction [sender] made, from the explorer, for when no node shows it any more. Null if the
     * explorer can't say.
     */
    suspend fun sentCallData(hash: String, sender: EvmAddress): ByteArray? {
        if (!network.explorerApiAvailable) return null
        return try {
            explorer.sentTransactions(sender).firstOrNull { it.hash == hash }?.input
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun withNotes(items: List<Activity>): List<Activity> = items.map {
        val note = notes[it.hash]
        if (note != null && it.note == null && it.kind is Activity.Kind.Received) it.copy(note = note) else it
    }

    /** After the wallet sends something: the next refresh goes to the explorer even within [MIN_INTERVAL_MS]. */
    fun invalidate() {
        invalidations.incrementAndGet()
        lastLoad = 0
    }

    /** [force] (pull-to-refresh) skips the [MIN_INTERVAL_MS] pause. */
    suspend fun refresh(force: Boolean = false) {
        mutex.withLock {
            sync()
            if (!network.explorerApiAvailable) {
                _state.value = ActivityState(items = emptyList(), unavailable = true)
                return
            }
            if (!cacheRead) readCache()
            if (!force && now() - lastLoad < MIN_INTERVAL_MS) return
            val owner = withContext(io) { seedVault.address() } ?: return
            _state.update { it.copy(refreshing = true) }
            val asked = invalidations.get()
            try {
                val (items, names) = load(owner)
                // The other wallet was opened while the explorer was answering: this list is not for the screen any more.
                if (loadedFor != profile.value) return
                // Something was sent while the explorer was answering: this list may miss it, so ask again next time.
                lastLoad = if (asked == invalidations.get()) now() else 0
                val shown = withNotes(items)
                val recipients = remembered(_state.value.recipients, shown)
                _state.value = ActivityState(shown, names, owner = owner, recipients = recipients)
                writeCache(shown, names, recipients)
            } catch (e: ChainException) {
                val problem = if (e.rateLimited) ActivityState.Problem.Busy else ActivityState.Problem.Offline
                _state.update { it.copy(refreshing = false, problem = problem, items = it.items) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An explorer reply nothing above expected: the last list stays, like when offline.
                _state.update { it.copy(refreshing = false, problem = ActivityState.Problem.Offline) }
            } finally {
                // Also when the refresh was cancelled half-way: the spinner must not stay forever.
                _state.update { if (it.refreshing) it.copy(refreshing = false) else it }
            }
        }
    }

    private suspend fun load(owner: EvmAddress): Pair<List<Activity>, Map<EvmAddress, String>> = coroutineScope {
        // Transfers first: the transaction lists asked for afterwards then hold everything the transfers refer to, so a
        // payment made meanwhile can't look like money somebody else took.
        val transfers = explorer.tokenTransfers(owner)
        val txs = async { explorer.transactions(owner) }
        val sent = async {
            try {
                explorer.sentTransactions(owner)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // A second source only: the history stands without it.
            }
        }
        val all = txs.await()
        val own = sent.await()
        val txList = (all + own.orEmpty()).distinctBy { it.hash }
        val since = minOf(coveredSince(all), own?.let(::coveredSince) ?: Long.MAX_VALUE)
        val items = HistoryBuilder.build(owner, network, txList, transfers, ownSentSince = since)
        // Contract names: the explorer already named the called contracts; spenders need their own lookup.
        val names = HashMap(_state.value.names)
        txList.forEach { tx -> if (tx.to != null && tx.toName != null) names[tx.to!!] = tx.toName!! }
        val spenders = items.mapNotNull { (it.kind as? Activity.Kind.Approved)?.spender ?: (it.kind as? Activity.Kind.Revoked)?.spender }.toSet()
        for (spender in spenders - names.keys) {
            runCatching { explorer.contractName(spender) }.getOrNull()?.let { names[spender] = it }
        }
        items to names
    }

    /** The time after which one explorer page lists everything: all of it, unless the page is full. */
    private fun coveredSince(page: List<ExplorerTx>): Long =
        if (page.size < EXPLORER_PAGE) 0 else page.minOf { it.timestamp }

    /** [known] with the recipients of the successful payments in [items], newest last and at most [MAX_RECIPIENTS]. */
    private fun remembered(known: Collection<EvmAddress>, items: List<Activity>): Set<EvmAddress> {
        val result = LinkedHashSet(known)
        items.asReversed().forEach {
            val kind = it.kind
            if (kind is Activity.Kind.Sent && !it.failed) {
                result.remove(kind.to)
                result.add(kind.to)
            }
        }
        while (result.size > MAX_RECIPIENTS) result.remove(result.first())
        return result
    }

    /**
     * Shows the cached list until the explorer answers. Marked as read only when the file is missing or was read: a
     * file that failed to open (a Keystore hiccup, say) is tried again on the next refresh instead of being given up
     * on until the app restarts.
     */
    private suspend fun readCache() {
        if (loadedFor == WalletProfile.DECOY) {
            // The decoy's history is kept in memory only (see writeCache): there is no file to read.
            cacheRead = true
            return
        }
        val cached = withContext(io) {
            val file = AtomicFile(cacheFileOf())
            if (!file.baseFile.exists()) return@withContext Result.success(null)
            runCatching {
                val text = sealer.open(file.readBounded()).decodeToString()
                Cached(ActivityCodec.decode(text, network), ActivityCodec.decodeRecipients(text), ActivityCodec.decodeNotes(text))
            }
        }
        if (cached.isFailure) return
        cacheRead = true
        val saved = cached.getOrNull() ?: return
        val (items, names) = saved.history
        saved.notes.forEach { (hash, note) -> notes.putIfAbsent(hash, note) }
        // A file from before recipients were kept still names the ones among its entries.
        val recipients = remembered(saved.recipients, items)
        _state.update {
            if (it.items == null) it.copy(items = withNotes(items.take(CACHE_SIZE)), names = names, recipients = recipients) else it
        }
    }

    private class Cached(
        val history: Pair<List<Activity>, Map<EvmAddress, String>>,
        val recipients: List<EvmAddress>,
        val notes: Map<String, String>,
    )

    private suspend fun writeCache(items: List<Activity>, names: Map<EvmAddress, String>, recipients: Set<EvmAddress>) = withContext(io) {
        if (loadedFor != profile.value) return@withContext // the wallet changed meanwhile: only a cache
        // Never a file for the decoy: one next to the PIN vault would show that a second wallet exists, and it would
        // stay behind after a panic PIN. Its history comes from the explorer again on the next start.
        if (loadedFor == WalletProfile.DECOY) return@withContext
        val file = AtomicFile(cacheFileOf())
        val out = try {
            file.startWrite()
        } catch (_: Exception) {
            return@withContext // only a cache
        }
        try {
            val text = ActivityCodec.encode(items.take(CACHE_SIZE), names, recipients, notes)
            val sealed = sealer.seal(text.encodeToByteArray())
            // The file and the key were picked for the wallet open at the start; check it is still the same one.
            if (loadedFor != profile.value) {
                file.failWrite(out)
                return@withContext
            }
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    companion object {
        const val CACHE_SIZE = 50
        const val MAX_RECIPIENTS = 500
        private const val MAX_NOTES = 100

        /** How many transactions the explorer puts on one page. */
        private const val EXPLORER_PAGE = 50
        const val MIN_INTERVAL_MS = 30_000L
    }
}
