package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ActivityCodec
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerPage
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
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
import kotlinx.coroutines.delay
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
    /** Whether older entries than the ones in [items] can be asked for ([ActivityRepository.loadOlder]). */
    val older: Older = Older.Unknown,
) {
    /** What history says about which addresses the person knows, for the look-alike check. */
    fun knownFromHistory(): List<KnownAddress> =
        recipients.map { KnownAddress(it, KnownAddress.Source.SentTo) } + LookAlikes.fromHistory(items.orEmpty())

    enum class Older {
        /** The explorer hasn't answered yet (the saved list is shown). */
        Unknown,

        /** There is more. */
        More,
        Loading,

        /** The last try didn't work. */
        Failed,

        /** [items] goes back to the wallet's first payment. */
        None,
    }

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

    /** What the explorer has said so far, for as long as the app runs: older pages are added to it. */
    private var pages = Pages()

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
        pages = Pages()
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
                _state.value = ActivityState(shown, names, owner = owner, recipients = recipients, older = olderNow())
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

    /**
     * Adds the next older page of each list to the history. Does nothing before the first [refresh] or when there is no
     * more. A failure leaves the list as it is ([ActivityState.Older.Failed]), and the next call tries again.
     */
    suspend fun loadOlder() = loadOlder(maxPages = 1)

    /**
     * Everything back to the first payment, for an export, at most [MAX_PAGES] pages at a time. True when the whole
     * history is in [state] then.
     */
    suspend fun loadAll(): Boolean {
        refresh()
        loadOlder(MAX_PAGES)
        return _state.value.older == ActivityState.Older.None
    }

    /** What was read before a failure is kept. The list is only put together once, after the last page. */
    private suspend fun loadOlder(maxPages: Int) {
        mutex.withLock {
            sync()
            val owner = _state.value.owner ?: return
            if (!pages.hasMore) return
            _state.update { it.copy(older = ActivityState.Older.Loading) }
            var read = pages
            var failed = false
            try {
                for (page in 1..maxPages) {
                    if (!read.hasMore) break
                    if (page > 1) delay(PAGE_PAUSE_MS)
                    read = if (maxPages == 1) nextPages(read, owner) else patiently { nextPages(read, owner) }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(older = ActivityState.Older.More) }
                throw e
            } catch (_: Exception) {
                failed = true
            }
            if (loadedFor != profile.value) return
            if (read !== pages) {
                pages = read
                val (items, names) = build(owner)
                val shown = withNotes(items)
                val recipients = remembered(_state.value.recipients, shown)
                _state.update { it.copy(items = shown, names = names, recipients = recipients) }
            }
            _state.update { it.copy(older = if (failed) ActivityState.Older.Failed else olderNow()) }
        }
    }

    /**
     * An export asks for more pages than the explorer (or the server in front of it) gives out per minute: told to slow
     * down, it waits and asks for the same page again. Nobody waits like that for a single page.
     */
    private suspend fun <T> patiently(ask: suspend () -> T): T {
        repeat(BUSY_RETRIES) {
            try {
                return ask()
            } catch (e: ChainException) {
                if (!e.rateLimited) throw e
            }
            delay(BUSY_PAUSE_MS)
        }
        return ask()
    }

    private fun olderNow() = if (pages.hasMore) ActivityState.Older.More else ActivityState.Older.None

    private suspend fun nextPages(known: Pages, owner: EvmAddress): Pages = coroutineScope {
        val transfers = async { known.transfers.next?.let { explorer.tokenTransfersPage(owner, it) } }
        val txs = async { known.txs.next?.let { explorer.transactionsPage(owner, sentOnly = false, cursor = it) } }
        val sent = async { known.sent?.next?.let { explorer.transactionsPage(owner, sentOnly = true, cursor = it) } }
        Pages(
            transfers = known.transfers.plusOlder(transfers.await()),
            txs = known.txs.plusOlder(txs.await()),
            sent = known.sent?.plusOlder(sent.await()),
        )
    }

    private suspend fun load(owner: EvmAddress): Pair<List<Activity>, Map<EvmAddress, String>> = coroutineScope {
        // Transfers first: the transaction lists asked for afterwards then hold everything the transfers refer to, so a
        // payment made meanwhile can't look like money somebody else took.
        val transfers = explorer.tokenTransfersPage(owner, cursor = null)
        val txs = async { explorer.transactionsPage(owner, sentOnly = false, cursor = null) }
        val sent = async {
            try {
                explorer.transactionsPage(owner, sentOnly = true, cursor = null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // A second source only: the history stands without it.
            }
        }
        val all = txs.await()
        val own = sent.await()
        val known = pages
        pages = Pages(
            transfers = known.transfers.withNewest(transfers),
            txs = known.txs.withNewest(all),
            sent = own?.let { (known.sent ?: Listed({ tx: ExplorerTx -> tx.hash }, { it.timestamp })).withNewest(it) },
        )
        build(owner)
    }

    /** The history as [pages] tells it, with the names of the contracts in it. */
    private suspend fun build(owner: EvmAddress): Pair<List<Activity>, Map<EvmAddress, String>> {
        val (transfers, all, own) = pages
        val txList = (all.items + own?.items.orEmpty()).distinctBy { it.hash }
        val since = minOf(all.coveredSince, own?.coveredSince ?: Long.MAX_VALUE)
        // Thousands of entries are work for a background thread.
        val items = withContext(io) { HistoryBuilder.build(owner, network, txList, transfers.items, ownSentSince = since) }
        // Contract names: the explorer already named the called contracts; spenders need their own lookup.
        val names = HashMap(_state.value.names)
        txList.forEach { tx -> if (tx.to != null && tx.toName != null) names[tx.to!!] = tx.toName!! }
        val spenders = items.mapNotNull { (it.kind as? Activity.Kind.Approved)?.spender ?: (it.kind as? Activity.Kind.Revoked)?.spender }.toSet()
        for (spender in spenders - names.keys) {
            runCatching { explorer.contractName(spender) }.getOrNull()?.let { names[spender] = it }
        }
        return items to names
    }

    /** The explorer's three lists as far as they were read. [sent] is a second source only: null when it didn't answer. */
    private data class Pages(
        // Several transfers can share a transaction, and even be alike: they are told apart by everything they say.
        val transfers: Listed<ExplorerTokenTransfer> = Listed({ it }, { it.timestamp }),
        val txs: Listed<ExplorerTx> = Listed({ it.hash }, { it.timestamp }),
        val sent: Listed<ExplorerTx>? = null,
    ) {
        val hasMore: Boolean get() = transfers.next != null || txs.next != null || sent?.next != null
    }

    /** One list read page by page, newest first. */
    private class Listed<T>(
        private val keyOf: (T) -> Any,
        private val timeOf: (T) -> Long,
        val items: List<T> = emptyList(),
        val next: String? = null,
        /** The time after which the list is known to be complete: 0 when it was read to the end. */
        val coveredSince: Long = 0,
    ) {
        /** A fresh first page. Older pages stay when it reaches back to them; otherwise there is a gap, and it starts over. */
        fun withNewest(page: ExplorerPage<T>): Listed<T> {
            val fresh = Listed(keyOf, timeOf, page.items, page.next, covered(page))
            if (items.isEmpty() || page.next == null) return fresh
            val seen = page.items.mapTo(HashSet(), keyOf)
            val rest = items.filter { keyOf(it) !in seen }
            if (rest.size == items.size) return fresh
            return Listed(keyOf, timeOf, page.items + rest, next, coveredSince)
        }

        fun plusOlder(page: ExplorerPage<T>?): Listed<T> {
            if (page == null) return this
            val seen = items.mapTo(HashSet(), keyOf)
            return Listed(keyOf, timeOf, items + page.items.filter { keyOf(it) !in seen }, page.next, covered(page))
        }

        /** A full page without a next one is a source that can't page: more may be behind it. */
        private fun covered(page: ExplorerPage<T>): Long =
            if (page.next == null && page.items.size < EXPLORER_PAGE) 0 else page.items.minOfOrNull(timeOf) ?: coveredSince
    }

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

        /** An export stops here: 100 pages are thousands of payments. */
        const val MAX_PAGES = 100

        /** Between the pages of an export, so the explorer isn't flooded. */
        private const val PAGE_PAUSE_MS = 300L

        /** Long enough for the server's limit (30 requests a minute) to let one page's three requests through. */
        private const val BUSY_PAUSE_MS = 8_000L
        private const val BUSY_RETRIES = 3
    }
}
