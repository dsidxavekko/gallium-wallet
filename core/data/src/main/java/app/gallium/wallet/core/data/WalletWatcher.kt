package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one look at the wallet found. */
data class WatchReport(val received: List<Received>, val suspicious: List<Suspicion>) {
    val isEmpty: Boolean get() = received.isEmpty() && suspicious.isEmpty()

    companion object {
        val NOTHING = WatchReport(emptyList(), emptyList())
    }
}

/** Which parts of a [WatchReport] actually reached the person (a notification was posted). */
data class Delivery(val received: Boolean, val suspicious: Boolean) {
    companion object {
        val ALL = Delivery(received = true, suspicious = true)
        val NONE = Delivery(received = false, suspicious = false)
    }
}

/**
 * Taken by Home right before it reads the balances it is about to show (see [WalletWatcher.startSeen]). Process-local:
 * it says what had happened by then, so [WalletWatcher.markSeen] can refuse a picture that is already out of date.
 */
class SeenMark(
    internal val ownSent: Long,
    internal val looksStarted: Long,
    internal val leaves: Long,
)

/** What Home tells the background check: the balances it put on screen. A seam, so Home can be tested without a watcher. */
interface SeenBalances {
    /** Right before reading the balances to show; null when nothing should be recorded (the decoy wallet). */
    suspend fun start(): SeenMark?

    /** The balances read after [mark] are on screen now. */
    suspend fun shown(mark: SeenMark, balances: Map<Asset, TokenAmount>)

    companion object {
        fun of(watcher: WalletWatcher): SeenBalances = object : SeenBalances {
            override suspend fun start() = watcher.startSeen()
            override suspend fun shown(mark: SeenMark, balances: Map<Asset, TokenAmount>) = watcher.markSeen(mark, balances)
        }
    }
}

/**
 * Looks at the wallet in the background and says what arrived ([IncomingMoney]) and what happened that the
 * person may not have done ([SuspiciousActivity]). The phone can't be pushed to (no server in v1), so this is polled.
 *
 * One look reads the chain once, whichever alerts are switched on. Money is measured from what the person already
 * knows about: what the last notification told them, or what Home showed them since ([markSeen]). A look never moves
 * that baseline past money nobody was told about, so a quiet look only delays news, never swallows it.
 *
 * Only the real wallet is watched (the decoy has no alerts); every read and write names it explicitly, so a look
 * that straddles an unlock of the decoy can't mix the two. Looks and [markSeen] run one at a time.
 */
@Singleton
class WalletWatcher internal constructor(
    private val vault: SeedVault,
    private val readBalances: suspend (EvmAddress) -> Map<Asset, TokenAmount>,
    private val readNonce: suspend (EvmAddress) -> BigInteger,
    /** Null where the explorer can't be asked (mainnet for now): permissions are then not watched. */
    private val readPermissions: (suspend (EvmAddress) -> Set<PermissionKey>)?,
    private val balanceStore: IncomingStore,
    private val watchStore: WatchStore,
    /** The wallet open right now. */
    private val openWallet: () -> WalletProfile,
) {
    @Inject constructor(
        vault: SeedVault,
        balances: AssetBalances,
        rpc: ChainRpc,
        scanner: AllowanceScanner,
        network: ArcNetwork,
        balanceStore: IncomingStore,
        watchStore: WatchStore,
        profile: ActiveProfile,
    ) : this(
        vault,
        balances::of,
        rpc::nonce,
        if (network.explorerApiAvailable) permissionReader(scanner) else null,
        balanceStore,
        watchStore,
        { profile.current },
    )

    private val mutex = Mutex()

    /** Looks started in this process; only changed under [mutex]. */
    @Volatile private var looksStarted = 0L

    /** Times the person left the app in this process. */
    private val leaves = AtomicLong()

    /**
     * Throws [ChainException] when balances or the transaction count can't be read; nothing is saved then.
     * A permission scan that fails, or misses part of Circle's tokens, only skips the permission check this time.
     *
     * [deliver] shows the report and says which parts reached the person. What could not be shown is not taken as
     * told: the next look finds it again.
     */
    suspend fun check(
        incoming: Boolean = true,
        suspicious: Boolean = true,
        deliver: suspend (WatchReport) -> Delivery = { Delivery.ALL },
    ): WatchReport = mutex.withLock {
        if (openWallet() != WATCHED) return WatchReport.NOTHING
        val owner = vault.address() ?: return WatchReport.NOTHING
        // The address must be the real wallet's: the decoy may have been opened while it was read.
        if (openWallet() != WATCHED) return WatchReport.NOTHING
        looksStarted++
        val memory = watchStore.read(WATCHED)
        // Our count is read before the chain's, so a payment counted here is certainly in the chain's count too.
        var ownSent = watchStore.ownSent(WATCHED)
        var balances = readBalances(owner)
        var nonce = readNonce(owner)
        // The other way round is not certain: a payment being sent right now is in the chain's count before the app
        // has counted it (that happens once its receipt is in). So a surplus is looked at again before it is believed.
        // Both are read anew each time: a payment sent meanwhile adds to both and can't explain away someone else's.
        var waits = 0
        while (waits < SETTLE_ATTEMPTS && sentElsewhere(memory, nonce, ownSent)) {
            delay(SETTLE_MILLIS)
            ownSent = watchStore.ownSent(WATCHED)
            balances = readBalances(owner)
            nonce = readNonce(owner)
            waits++
        }
        val permissions = if (suspicious) readPermissions?.let { read -> permissionsOrNull(read, owner) } else null

        val snapshot = balanceStore.read(WATCHED)
        // An older version made the previous look: assume the app was used, so nothing it did is called suspicious.
        val appUsed = snapshot.usesAtLook == null || snapshot.uses != snapshot.usesAtLook

        val appSentSince = ownSent != snapshot.announcedOwnSent
        val money = IncomingMoney.look(snapshot.announced, appSentSince, balances)
        val received = if (incoming) money.received else emptyList()
        val found = if (suspicious) {
            val before = WatchBaseline(snapshot.balances, memory.nonce, memory.ownSent, memory.permissions)
            SuspiciousActivity.detect(before, WatchLook(balances, nonce, ownSent, permissions), appUsed)
        } else {
            emptyList()
        }
        val report = WatchReport(received, found)
        val delivered = if (report.isEmpty) Delivery.ALL else deliver(report)

        // With the money switch off, arrivals are remembered as known: turning it on later does not announce old money.
        if (!incoming || received.isEmpty() || delivered.received) {
            balanceStore.saveAnnounced(WATCHED, money.after, ownSent)
        } else {
            // Not shown: keep the announced assets where they were, and still treat the app's payments as unexplained.
            balanceStore.saveAnnounced(WATCHED, money.undelivered, snapshot.announcedOwnSent)
        }
        if (found.isEmpty() || delivered.suspicious) {
            balanceStore.saveLook(WATCHED, balances, snapshot.uses)
            // Permissions are only kept fresh while that alert is on: after a pause the first look starts over.
            watchStore.save(WATCHED, nonce, ownSent, if (suspicious) permissions ?: memory.permissions else null)
        }
        report
    }

    /** The person opened or left the app. */
    suspend fun markAppUsed() {
        if (openWallet() == WATCHED) balanceStore.markUsed(WATCHED)
    }

    /**
     * The person left the app. Counted in memory at once (not suspended), so balances Home was still loading when they
     * left are not taken as seen.
     */
    fun noteLeft() {
        leaves.incrementAndGet()
    }

    /** Null for the decoy wallet: it has no alerts. Call right before reading the balances Home is about to show. */
    suspend fun startSeen(): SeenMark? {
        if (openWallet() != WATCHED) return null
        return SeenMark(watchStore.ownSent(WATCHED), looksStarted, leaves.get())
    }

    /**
     * Home showed [balances] (read after [mark] was taken) to the person: they are now known, and money is measured
     * from them. Ignored when a look started after [mark] (its newer reading stays) or the person left the app in
     * between (the balances were never on screen), and for the decoy wallet.
     */
    suspend fun markSeen(mark: SeenMark, balances: Map<Asset, TokenAmount>) = mutex.withLock {
        if (openWallet() != WATCHED) return@withLock
        if (mark.looksStarted != looksStarted || mark.leaves != leaves.get()) return@withLock
        balanceStore.saveAnnounced(WATCHED, balances, mark.ownSent)
    }

    /** Alerts were turned off: forget everything, so turning them on later starts from scratch. */
    suspend fun forget() = mutex.withLock {
        balanceStore.clear(WATCHED)
        watchStore.clear(WATCHED)
    }

    /** Whether the wallet's count grew by more than the app sent since [memory] was taken. */
    private fun sentElsewhere(memory: WatchMemory, nonce: BigInteger, ownSent: Long): Boolean {
        val before = memory.nonce ?: return false
        return nonce - before > BigInteger.valueOf((ownSent - memory.ownSent).coerceAtLeast(0))
    }

    private suspend fun permissionsOrNull(read: suspend (EvmAddress) -> Set<PermissionKey>, owner: EvmAddress): Set<PermissionKey>? =
        try {
            read(owner)
        } catch (_: ChainException) {
            null
        }

    internal companion object {
        /** The decoy wallet has no alerts, so only the real one is ever watched. */
        private val WATCHED = WalletProfile.REAL

        /** A payment is counted when its receipt is in (at most 5 s after sending): wait a little longer than that. */
        private const val SETTLE_ATTEMPTS = 3
        private const val SETTLE_MILLIS = 5_000L

        /**
         * Only Circle's tokens: any contract can emit an Approval naming this wallet, and an alert for it would be a
         * free way to scare the person into "fixing" it on a phishing site. A scan that may have missed one of
         * Circle's counts as not having looked.
         */
        fun permissionReader(scanner: AllowanceScanner): suspend (EvmAddress) -> Set<PermissionKey> = { owner ->
            val report = scanner.scanReport(owner)
            if (!report.circleComplete) throw ChainException("Permissions could only be read in part")
            report.allowances.filter { it.official != null }.map { PermissionKey(it.token, it.spender, it.unlimited) }.toSet()
        }
    }
}
