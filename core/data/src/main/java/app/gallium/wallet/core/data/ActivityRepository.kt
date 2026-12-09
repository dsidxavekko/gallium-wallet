package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ActivityCodec
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.HistoryBuilder
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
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
) {
    enum class Problem {
        /** No connection: the cached list is shown. */
        Offline,

        /** The explorer asked us to slow down (HTTP 429): the cached list is shown. */
        Busy,
    }
}

/**
 * Loads history from the explorer (two requests: transactions and token transfers) and keeps the last
 * [CACHE_SIZE] items in an encrypted file, so the list shows instantly and offline (the real wallet only: the decoy's
 * list stays in memory). Automatic refreshes run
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
        loadedFor = active
    }

    fun find(hash: String): Activity? = _state.value.items?.firstOrNull { it.hash == hash }

    /** After the wallet sends something: the next refresh goes to the explorer even within [MIN_INTERVAL_MS]. */
    fun invalidate() {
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
            try {
                val (items, names) = load(owner)
                // The other wallet was opened while the explorer was answering: this list is not for the screen any more.
                if (loadedFor != profile.value) return
                lastLoad = now()
                _state.value = ActivityState(items, names, owner = owner)
                writeCache(items, names)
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
        val txs = async { explorer.transactions(owner) }
        val transfers = async { explorer.tokenTransfers(owner) }
        val txList = txs.await()
        val items = HistoryBuilder.build(owner, network, txList, transfers.await())
        // Contract names: the explorer already named the called contracts; spenders need their own lookup.
        val names = HashMap(_state.value.names)
        txList.forEach { tx -> if (tx.to != null && tx.toName != null) names[tx.to!!] = tx.toName!! }
        val spenders = items.mapNotNull { (it.kind as? Activity.Kind.Approved)?.spender ?: (it.kind as? Activity.Kind.Revoked)?.spender }.toSet()
        for (spender in spenders - names.keys) {
            runCatching { explorer.contractName(spender) }.getOrNull()?.let { names[spender] = it }
        }
        items to names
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
            runCatching { ActivityCodec.decode(sealer.open(file.readBounded()).decodeToString(), network) }
        }
        if (cached.isFailure) return
        cacheRead = true
        val (items, names) = cached.getOrNull() ?: return
        _state.update { if (it.items == null) it.copy(items = items.take(CACHE_SIZE), names = names) else it }
    }

    private suspend fun writeCache(items: List<Activity>, names: Map<EvmAddress, String>) = withContext(io) {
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
            val sealed = sealer.seal(ActivityCodec.encode(items.take(CACHE_SIZE), names).encodeToByteArray())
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
        const val MIN_INTERVAL_MS = 30_000L
    }
}
