package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A transfer the person asked to send later. It is only a reminder: it holds no signature and no key,
 * and nothing leaves the wallet until the person confirms it in Send at [at] or later.
 *
 * [at] is when the reminder is due (epoch milliseconds). [amount] is in the asset's own units
 * (18 decimals for USDC, which is native on Arc; 6 for EURC and USYC).
 */
data class ScheduledTransfer(
    val id: String,
    val chainId: Long,
    val asset: Asset,
    val to: EvmAddress,
    val amount: TokenAmount,
    val at: Long,
)

/** Transfers waiting for their time. Stored on the device only. */
interface ScheduledTransfers {
    /** Soonest first. Empty until the file is read (a few ms after start). */
    val transfers: StateFlow<List<ScheduledTransfer>>

    /** Returns once the file has been read, so an empty [transfers] can be told from "not loaded yet". */
    suspend fun awaitLoaded()

    /**
     * The transfer with this id, or null if it was cancelled or sent. Waits until the file has been read, and throws
     * [java.io.IOException] when it can't be: that says nothing about the transfer, which must not be given up.
     */
    suspend fun get(id: String): ScheduledTransfer?

    suspend fun add(transfer: ScheduledTransfer)

    suspend fun remove(id: String)
}

/** One transfer per line: `id asset address units chainId at`. Plain tokens, so a damaged line can only be skipped. */
internal object ScheduledCodec {
    /** More lines than this are a damaged file, not a person's schedule. */
    const val MAX_LINES = 200

    private val ID = Regex("^[A-Za-z0-9-]{1,64}$")
    private val DIGITS = Regex("^[0-9]{1,78}$")

    fun encode(transfers: List<ScheduledTransfer>): ByteArray =
        transfers.joinToString("\n") { t ->
            "${t.id} ${t.asset.name} ${t.to.checksummed} ${t.amount.units} ${t.chainId} ${t.at}"
        }.encodeToByteArray()

    /** Skips lines it can't read rather than losing the whole list. */
    fun decode(bytes: ByteArray): List<ScheduledTransfer> =
        bytes.decodeToString().lineSequence().take(MAX_LINES).mapNotNull(::line).distinctBy { it.id }.toList()

    private fun line(text: String): ScheduledTransfer? {
        val parts = text.split(' ')
        if (parts.size != 6) return null
        return runCatching {
            val asset = Asset.entries.first { it.name == parts[1] }
            val units = parts[3].also { require(DIGITS.matches(it)) }.let(::BigInteger)
            val chainId = parts[4].toLong().also { require(it > 0) }
            val at = parts[5].toLong().also { require(it >= 0) }
            ScheduledTransfer(
                id = parts[0].also { require(ID.matches(it)) },
                chainId = chainId,
                asset = asset,
                to = EvmAddress.fromAnyCase(parts[2]),
                // TokenAmount refuses anything beyond uint256.
                amount = TokenAmount(units, asset.decimals),
                at = at,
            )
        }.getOrNull()
    }
}

/** [ScheduledTransfers] in one encrypted file, rewritten atomically on every change. */
class FileScheduledTransfers(
    private val fileOf: () -> File,
    private val sealer: Sealer,
    private val io: CoroutineDispatcher,
    private val profile: StateFlow<WalletProfile> = NoProfile,
) : ScheduledTransfers {

    constructor(file: File, sealer: Sealer, io: CoroutineDispatcher) : this({ file }, sealer, io)

    private val mutex = Mutex()
    private val _transfers = MutableStateFlow<List<ScheduledTransfer>>(emptyList())
    override val transfers: StateFlow<List<ScheduledTransfer>> = _transfers.asStateFlow()

    /** The wallet whose transfers are in [_transfers] now; the file and key are resolved for the active wallet on every access. */
    private var loadedFor: WalletProfile? = null

    init {
        backgroundScope(io).launch {
            profile.collect {
                // The other wallet's transfers disappear at once; the new ones are read under the lock.
                if (it != loadedFor) _transfers.value = emptyList()
                mutex.withLock { sync() }
            }
        }
    }

    /** Under [mutex]: when the active wallet changed, drops the old transfers and reads the new wallet's file. */
    private suspend fun sync() {
        val active = profile.value
        if (loadedFor == active) return
        _transfers.value = emptyList()
        val list = read()
        unreadable = list == null
        _transfers.value = sorted(list.orEmpty())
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
        _transfers.value = sorted(again)
    }

    override suspend fun awaitLoaded() = mutex.withLock { sync() }

    override suspend fun get(id: String): ScheduledTransfer? {
        awaitLoaded()
        mutex.withLock { ensureReadable() }
        return _transfers.value.firstOrNull { it.id == id }
    }

    override suspend fun add(transfer: ScheduledTransfer) {
        awaitLoaded()
        mutex.withLock {
            ensureReadable()
            val others = _transfers.value.filter { it.id != transfer.id }
            // The file is read back with at most this many: one more would silently drop a reminder on the next
            // start. Refused instead, so the person sees it was not saved.
            if (others.size >= ScheduledCodec.MAX_LINES) throw IOException("Too many scheduled transfers")
            write(others + transfer)
        }
    }

    override suspend fun remove(id: String) {
        awaitLoaded()
        mutex.withLock {
            ensureReadable()
            val list = _transfers.value
            if (list.any { it.id == id }) write(list.filter { it.id != id })
        }
    }

    /** Null when the file exists but can't be opened. */
    private suspend fun read(): List<ScheduledTransfer>? = withContext(io) {
        val file = AtomicFile(fileOf())
        if (!file.baseFile.exists()) return@withContext emptyList()
        runCatching { ScheduledCodec.decode(sealer.open(file.readBounded())) }.getOrNull()
    }

    private suspend fun write(list: List<ScheduledTransfer>) {
        checkProfile()
        // The file and the key are picked for the wallet that is open now; the check after sealing makes sure it
        // is still the same one, so one wallet's data is never written into the other wallet's file.
        val target = fileOf()
        withContext(io) {
            val file = AtomicFile(target)
            val out = file.startWrite()
            try {
                val sealed = sealer.seal(ScheduledCodec.encode(list))
                checkProfile()
                out.write(sealed)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
        _transfers.value = sorted(list)
    }

    private fun sorted(list: List<ScheduledTransfer>) = list.sortedWith(compareBy<ScheduledTransfer> { it.at }.thenBy { it.id })
}
