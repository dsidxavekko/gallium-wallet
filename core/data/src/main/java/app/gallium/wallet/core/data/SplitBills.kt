package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How the wallet knows a share was paid. */
sealed interface SharePaid {
    /** The person ticked it off themselves (cash, another wallet, another amount). */
    data object ByHand : SharePaid

    /** An incoming transfer of exactly the share, from the friend's saved address. */
    data class Transfer(val hash: String) : SharePaid
}

/**
 * One friend's part of a bill. [name] is the contact name when the bill was made, kept so the row still reads
 * well if the contact is renamed or deleted later. [paid] is null while the wallet is still waiting.
 */
data class BillShare(val person: EvmAddress, val name: String, val amount: TokenAmount, val paid: SharePaid? = null)

/**
 * A bill split between friends: what each of them was asked for, and who has paid. It is only a note for the
 * person: nothing is signed or sent because of it. [total] and every share are in [asset]'s own units.
 */
data class SplitBill(
    val id: String,
    val chainId: Long,
    val asset: Asset,
    val total: TokenAmount,
    /** Epoch milliseconds. Payments older than this can't be for this bill. */
    val createdAt: Long,
    val shares: List<BillShare>,
    /** What the bill was for ("Pizza"), if the person said. */
    val title: String? = null,
) {
    val paidCount: Int get() = shares.count { it.paid != null }
    val settled: Boolean get() = paidCount == shares.size
}

/** Bills the person split. Stored on the device only. */
interface SplitBills {
    /** Newest first. Empty until the file is read (a few ms after start). */
    val bills: StateFlow<List<SplitBill>>

    /** Returns once the file has been read, so an empty [bills] can be told from "not loaded yet". */
    suspend fun awaitLoaded()

    /**
     * Payments that were counted for a bill and no longer are (the bill was deleted, or the person said the match was
     * wrong). One payment pays for one thing: they are never matched automatically again.
     */
    val spent: Set<String> get() = emptySet()

    /** Changes the list in one step: [change] always sees the latest saved bills. Nothing is written if it returns them unchanged. */
    suspend fun update(change: (List<SplitBill>) -> List<SplitBill>)
}

suspend fun SplitBills.add(bill: SplitBill) = update { bills -> bills.filter { it.id != bill.id } + bill }

suspend fun SplitBills.remove(id: String) = update { bills -> bills.filter { it.id != id } }

/** Ticks [person]'s share of bill [id] as paid by hand, or (with [paid] = false) puts it back to waiting. */
suspend fun SplitBills.markPaid(id: String, person: EvmAddress, paid: Boolean) = update { bills ->
    bills.map { bill ->
        if (bill.id != id) {
            bill
        } else {
            bill.copy(shares = bill.shares.map { if (it.person == person) it.copy(paid = SharePaid.ByHand.takeIf { paid }) else it })
        }
    }
}

/** Matches incoming transfers to waiting shares. Pure: no network, no clock. */
object BillSettlement {
    /** A phone's clock and the chain's can disagree a little; a payment this much "before" the bill still counts. */
    const val CLOCK_SLACK_SECONDS = 120L

    /**
     * Marks a share as paid when [history] has a transfer of exactly that amount of the bill's asset from the
     * friend's address, made after the bill. One transfer pays one share: if a friend owes the same amount on
     * two bills, the older bill is settled first. Shares ticked by hand, bills of other networks and tokens that
     * only look like Circle's are left alone, as are the payments in [spent].
     */
    fun settle(bills: List<SplitBill>, history: List<Activity>, chainId: Long, spent: Set<String> = emptySet()): List<SplitBill> {
        val used = HashSet(spent).apply { addAll(transferHashes(bills)) }
        val incoming = history
            .filter { !it.failed && it.kind is Activity.Kind.Received }
            .sortedWith(compareBy<Activity> { it.timestamp }.thenBy { it.hash })
        val settled = HashMap<String, SplitBill>()
        for (bill in bills.sortedWith(compareBy<SplitBill> { it.createdAt }.thenBy { it.id })) {
            if (bill.chainId != chainId || bill.settled) continue
            val notBefore = bill.createdAt / 1_000 - CLOCK_SLACK_SECONDS
            val shares = bill.shares.map { share ->
                if (share.paid != null) return@map share
                val payment = incoming.firstOrNull { activity ->
                    val received = activity.kind as Activity.Kind.Received
                    val amount = received.money.amount
                    activity.hash !in used &&
                        activity.timestamp >= notBefore &&
                        received.from == share.person &&
                        received.money.asset == bill.asset &&
                        // History reports USDC with 6 decimals and the bill keeps 18: compare the value, not the units.
                        amount != null && amount.toBigDecimal().compareTo(share.amount.toBigDecimal()) == 0
                } ?: return@map share
                used += payment.hash
                share.copy(paid = SharePaid.Transfer(payment.hash))
            }
            if (shares != bill.shares) settled[bill.id] = bill.copy(shares = shares)
        }
        return if (settled.isEmpty()) bills else bills.map { settled[it.id] ?: it }
    }

    /** The payments that shares of [bills] are ticked off with. */
    internal fun transferHashes(bills: List<SplitBill>): List<String> =
        bills.flatMap { bill -> bill.shares.mapNotNull { (it.paid as? SharePaid.Transfer)?.hash } }
}

/**
 * One bill per block of lines: `B id asset totalUnits chainId createdAt [base64(title)]`, then one `S address base64(name) units paid`
 * per share, where `paid` is `-`, `hand` or the transaction hash. Before the bills, one `U hash` line per spent payment
 * (see [SplitBills.spent]); files from before there were any have none. Plain tokens, so a damaged line can only be skipped.
 */
internal object SplitBillCodec {
    /** More than this is a damaged file, not a person's bills. */
    const val MAX_BILLS = 100
    const val MAX_SHARES = 50

    /** Far more than history reaches back, so a payment old enough to be forgotten can't be matched anyway. */
    const val MAX_SPENT = 500
    private const val MAX_LINES = MAX_BILLS * (MAX_SHARES + 1) + MAX_SPENT

    private val ID = Regex("^[A-Za-z0-9-]{1,64}$")
    private val DIGITS = Regex("^[0-9]{1,78}$")
    private val HASH = Regex("^0x[0-9a-fA-F]{64}$")

    fun encode(bills: List<SplitBill>, spent: Collection<String> = emptyList()): ByteArray = buildString {
        for (hash in spent) append("U $hash\n")
        for (bill in bills) {
            append("B ${bill.id} ${bill.asset.name} ${bill.total.units} ${bill.chainId} ${bill.createdAt}${bill.title?.let { " " + base64(it) }.orEmpty()}\n")
            for (share in bill.shares) {
                val name = base64(share.name)
                val paid = when (val p = share.paid) {
                    null -> "-"
                    SharePaid.ByHand -> "hand"
                    is SharePaid.Transfer -> p.hash
                }
                append("S ${share.person.checksummed} $name ${share.amount.units} $paid\n")
            }
        }
    }.encodeToByteArray()

    private fun base64(text: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(text.encodeToByteArray())

    private fun text(base64: String): String? = ContactRules.clean(Base64.getUrlDecoder().decode(base64).decodeToString())

    /**
     * What [bills] (newest first) can be written as so that [decode] reads all of it back: beyond [MAX_BILLS], the
     * oldest bills everyone has paid go first. Throws [IOException] (nothing is written) when that is not enough, or a
     * bill has more than [MAX_SHARES] shares, instead of letting the next start drop bills or shares without a word.
     */
    fun fit(bills: List<SplitBill>): List<SplitBill> {
        if (bills.any { it.shares.size > MAX_SHARES }) throw IOException("Too many people on one bill")
        if (bills.size <= MAX_BILLS) return bills
        val drop = bills.asReversed().filter { it.settled }.take(bills.size - MAX_BILLS).mapTo(HashSet()) { it.id }
        val kept = bills.filter { it.id !in drop }
        if (kept.size > MAX_BILLS) throw IOException("Too many bills")
        return kept
    }

    fun decodeSpent(bytes: ByteArray): List<String> =
        bytes.decodeToString().lineSequence().take(MAX_LINES)
            .filter { it.startsWith("U ") }
            .map { it.substring(2) }
            .filter(HASH::matches)
            .toList()
            .takeLast(MAX_SPENT)

    /** Skips what it can't read rather than losing every bill. A bill left without shares is dropped. */
    fun decode(bytes: ByteArray): List<SplitBill> {
        val bills = ArrayList<SplitBill>()
        var current: SplitBill? = null
        fun close() {
            current?.takeIf { it.shares.isNotEmpty() }?.let { bills += it }
            current = null
        }
        for (text in bytes.decodeToString().lineSequence().take(MAX_LINES)) {
            val parts = text.split(' ')
            when (parts[0]) {
                "B" -> {
                    close()
                    current = bill(parts)
                }
                "S" -> current?.let { bill ->
                    val share = share(parts, bill.asset) ?: return@let
                    if (bill.shares.size < MAX_SHARES && bill.shares.none { it.person == share.person }) {
                        current = bill.copy(shares = bill.shares + share)
                    }
                }
                // Anything else is damage: the shares after it must not be glued to the bill before it.
                else -> close()
            }
        }
        close()
        return bills.distinctBy { it.id }.take(MAX_BILLS)
    }

    private fun bill(parts: List<String>): SplitBill? {
        if (parts.size !in 6..7) return null
        return runCatching {
            val asset = Asset.entries.first { it.name == parts[2] }
            SplitBill(
                id = parts[1].also { require(ID.matches(it)) },
                chainId = parts[4].toLong().also { require(it > 0) },
                asset = asset,
                // TokenAmount refuses anything beyond uint256.
                total = TokenAmount(parts[3].also { require(DIGITS.matches(it)) }.let(::BigInteger), asset.decimals),
                createdAt = parts[5].toLong().also { require(it >= 0) },
                shares = emptyList(),
                // A damaged title costs the title, not the bill.
                title = parts.getOrNull(6)?.let { runCatching { text(it) }.getOrNull() },
            )
        }.getOrNull()
    }

    private fun share(parts: List<String>, asset: Asset): BillShare? {
        if (parts.size != 5) return null
        return runCatching {
            val amount = TokenAmount(parts[3].also { require(DIGITS.matches(it)) }.let(::BigInteger), asset.decimals)
            require(!amount.isZero)
            BillShare(
                person = EvmAddress.fromAnyCase(parts[1]),
                // The same rules as contact names: a damaged file can't bring in an empty, huge or control-character name.
                name = text(parts[2])!!,
                amount = amount,
                paid = when (val paid = parts[4]) {
                    "-" -> null
                    "hand" -> SharePaid.ByHand
                    else -> SharePaid.Transfer(paid.also { require(HASH.matches(it)) })
                },
            )
        }.getOrNull()
    }
}

/** [SplitBills] in one encrypted file, rewritten atomically on every change. */
class FileSplitBills(
    private val fileOf: () -> File,
    private val sealer: Sealer,
    private val io: CoroutineDispatcher,
    private val profile: StateFlow<WalletProfile> = NoProfile,
) : SplitBills {

    constructor(file: File, sealer: Sealer, io: CoroutineDispatcher) : this({ file }, sealer, io)

    private val mutex = Mutex()
    private val _bills = MutableStateFlow<List<SplitBill>>(emptyList())
    override val bills: StateFlow<List<SplitBill>> = _bills.asStateFlow()

    /** Oldest first, so the newest are the ones kept. */
    @Volatile
    private var spentNow: LinkedHashSet<String> = LinkedHashSet()
    override val spent: Set<String> get() = spentNow

    /** The wallet whose bills are in [_bills] now; the file and key are resolved for the active wallet on every access. */
    private var loadedFor: WalletProfile? = null

    init {
        backgroundScope(io).launch {
            profile.collect {
                // The other wallet's bills disappear at once; the new ones are read under the lock.
                if (it != loadedFor) _bills.value = emptyList()
                mutex.withLock { sync() }
            }
        }
    }

    /** Under [mutex]: when the active wallet changed, drops the old bills and reads the new wallet's file. */
    private suspend fun sync() {
        val active = profile.value
        if (loadedFor == active) return
        _bills.value = emptyList()
        spentNow = LinkedHashSet()
        val saved = read()
        unreadable = saved == null
        if (saved != null) show(saved)
        loadedFor = active
    }

    private fun checkProfile() {
        if (loadedFor != profile.value) throw IOException("The wallet changed; not writing")
    }

    /**
     * True when the file is there but couldn't be read (a Keystore hiccup, say). Writing the empty list then would
     * wipe what the person saved, so every change first reads the file again and refuses if it still can't.
     */
    private var unreadable = false

    private suspend fun ensureReadable() {
        sync()
        if (!unreadable) return
        val again = read() ?: throw IOException("Saved file can't be read; not overwriting it")
        unreadable = false
        show(again)
    }

    private fun show(saved: Saved) {
        spentNow = LinkedHashSet(saved.spent)
        _bills.value = sorted(saved.bills)
    }

    private class Saved(val bills: List<SplitBill>, val spent: List<String>)

    override suspend fun awaitLoaded() = mutex.withLock { sync() }

    override suspend fun update(change: (List<SplitBill>) -> List<SplitBill>) {
        awaitLoaded()
        mutex.withLock {
            ensureReadable()
            val before = _bills.value
            val after = SplitBillCodec.fit(sorted(change(before)))
            if (after != before) write(after)
        }
    }

    /** Null when the file exists but can't be opened. */
    private suspend fun read(): Saved? = withContext(io) {
        val file = AtomicFile(fileOf())
        if (!file.baseFile.exists()) return@withContext Saved(emptyList(), emptyList())
        runCatching {
            val plain = sealer.open(file.readBounded())
            Saved(SplitBillCodec.decode(plain), SplitBillCodec.decodeSpent(plain))
        }.getOrNull()
    }

    private suspend fun write(list: List<SplitBill>) {
        checkProfile()
        // The file and the key are picked for the wallet that is open now; the check after sealing makes sure it
        // is still the same one, so one wallet's data is never written into the other wallet's file.
        val target = fileOf()
        // Whatever was counted before and no longer is becomes spent.
        val stillCounted = BillSettlement.transferHashes(list).toSet()
        val nowSpent = (spentNow + BillSettlement.transferHashes(_bills.value).filter { it !in stillCounted })
            .filter { it !in stillCounted }
            .takeLast(SplitBillCodec.MAX_SPENT)
        withContext(io) {
            val file = AtomicFile(target)
            val out = file.startWrite()
            try {
                val sealed = sealer.seal(SplitBillCodec.encode(list, nowSpent))
                checkProfile()
                out.write(sealed)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
        spentNow = LinkedHashSet(nowSpent)
        _bills.value = list
    }

    private fun sorted(list: List<SplitBill>) = list.sortedWith(compareByDescending<SplitBill> { it.createdAt }.thenBy { it.id })
}

/** Looks at fresh history and ticks off the shares that were paid. */
@Singleton
class SplitBillChecker @Inject constructor(
    private val bills: SplitBills,
    private val history: ActivityRepository,
    private val network: ArcNetwork,
) {
    /** False on a network whose history the wallet can't read: shares can only be ticked by hand there. */
    val automatic: Boolean get() = network.explorerApiAvailable

    /**
     * [force] (pull-to-refresh) asks the explorer even if it was asked a moment ago. A file that can't be read or
     * written leaves the shares as they are: the next check tries again. Returns how many shares were ticked off now.
     */
    suspend fun check(force: Boolean = false): Int {
        if (!automatic) return 0
        bills.awaitLoaded()
        // Nothing waiting: don't spend the explorer's small request allowance.
        if (bills.bills.value.none { it.chainId == network.chainId && !it.settled }) return 0
        history.refresh(force)
        val items = history.state.value.items ?: return 0
        var paid = 0
        val saved = savingOrNull {
            bills.update { before ->
                BillSettlement.settle(before, items, network.chainId, bills.spent)
                    .also { after -> paid = after.sumOf { it.paidCount } - before.sumOf { it.paidCount } }
            }
        }
        return if (saved == null) 0 else paid
    }
}
