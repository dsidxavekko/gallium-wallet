package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.NoteKeys
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SenderKey
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One key per line: address and the compressed key in hex. A line whose key isn't that address's is dropped. */
internal object NoteKeyCodec {
    const val MAX_KEYS = 500

    fun encode(keys: Map<EvmAddress, ByteArray>): ByteArray =
        keys.entries.joinToString("\n") { (address, key) -> address.checksummed + " " + Hex.encode(key) }.encodeToByteArray()

    fun decode(bytes: ByteArray): Map<EvmAddress, ByteArray> {
        val keys = LinkedHashMap<EvmAddress, ByteArray>()
        bytes.decodeToString().lineSequence().forEach { line ->
            val parts = line.split(' ')
            if (parts.size != 2) return@forEach
            runCatching {
                val address = EvmAddress.fromAnyCase(parts[0])
                val key = Hex.decode(parts[1])
                if (SenderKey.belongsTo(key, address)) keys[address] = key
            }
        }
        while (keys.size > MAX_KEYS) keys.remove(keys.keys.first())
        return keys
    }
}

/**
 * [NoteKeys] in one encrypted file. The decoy wallet's are kept in memory only, like its history: a file that appears by
 * itself next to the PIN vault would show that a second wallet exists. A file that fails only costs another lookup.
 */
class FileNoteKeys(
    private val fileOf: () -> File,
    private val sealer: Sealer,
    private val io: CoroutineDispatcher,
    private val profile: StateFlow<WalletProfile> = NoProfile,
) : NoteKeys {

    constructor(file: File, sealer: Sealer, io: CoroutineDispatcher) : this({ file }, sealer, io)

    private val mutex = Mutex()
    private val decoyKeys = LinkedHashMap<EvmAddress, ByteArray>()

    override suspend fun get(address: EvmAddress): ByteArray? = mutex.withLock {
        if (profile.value == WalletProfile.DECOY) decoyKeys[address] else read()?.get(address)
    }

    override suspend fun put(address: EvmAddress, key: ByteArray): Unit = mutex.withLock {
        val wallet = profile.value
        if (wallet == WalletProfile.DECOY) {
            decoyKeys[address] = key
            return@withLock
        }
        val target = fileOf()
        // A file that is there but can't be opened now is left alone rather than overwritten.
        val keys = LinkedHashMap(read() ?: return@withLock)
        keys.remove(address)
        keys[address] = key
        while (keys.size > NoteKeyCodec.MAX_KEYS) keys.remove(keys.keys.first())
        withContext(io) {
            val file = AtomicFile(target)
            val out = try {
                file.startWrite()
            } catch (_: Exception) {
                return@withContext
            }
            try {
                val sealed = sealer.seal(NoteKeyCodec.encode(keys))
                // The file and the key were picked for the wallet open at the start; check it is still the same one.
                if (profile.value != wallet) {
                    file.failWrite(out)
                    return@withContext
                }
                out.write(sealed)
                file.finishWrite(out)
            } catch (e: CancellationException) {
                file.failWrite(out)
                throw e
            } catch (_: Exception) {
                file.failWrite(out)
            }
        }
    }

    private suspend fun read(): Map<EvmAddress, ByteArray>? = withContext(io) {
        val file = AtomicFile(fileOf())
        if (!file.baseFile.exists()) return@withContext emptyMap()
        runCatching { NoteKeyCodec.decode(sealer.open(file.readBounded())) }.getOrNull()
    }
}
