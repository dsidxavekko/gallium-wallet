package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The readable text of payment notes, by transaction hash. A note on the chain is encrypted for the recipient, so the
 * sender can't reopen it later: the app keeps what it sent. A received note is opened with a PIN or fingerprint once, and
 * the text is kept here so it doesn't ask again. Stored on the device only, encrypted at rest.
 */
interface PaymentNotes {
    /** Hash (lower case, "0x…") → text. Empty until the file is read (a few ms after start). */
    val notes: StateFlow<Map<String, String>>

    suspend fun awaitLoaded()

    /** Keeps [text] for [hash]. Newest notes are kept; the oldest go when there are more than [MAX_NOTES]. */
    suspend fun save(hash: String, text: String)

    companion object {
        const val MAX_NOTES = 500
    }
}

/** One note per line: hash base64url(text). A line that can't be read is skipped rather than losing the file. */
internal object PaymentNoteCodec {
    private val HASH = Regex("^0x[0-9a-f]{64}$")

    fun encode(notes: Map<String, String>): ByteArray =
        notes.entries.joinToString("\n") { (hash, text) ->
            hash + " " + Base64.getUrlEncoder().withoutPadding().encodeToString(text.encodeToByteArray())
        }.encodeToByteArray()

    fun decode(bytes: ByteArray): Map<String, String> {
        val notes = LinkedHashMap<String, String>()
        bytes.decodeToString().lineSequence().forEach { line ->
            val parts = line.split(' ')
            if (parts.size != 2) return@forEach
            runCatching {
                require(HASH.matches(parts[0]))
                val text = Base64.getUrlDecoder().decode(parts[1]).decodeToString()
                require(app.gallium.wallet.core.crypto.NoteCipher.isAcceptable(text))
                notes[parts[0]] = text
            }
        }
        return notes
    }
}

/** [PaymentNotes] in one encrypted file, rewritten atomically on every change. */
class FilePaymentNotes(
    file: File,
    private val sealer: Sealer,
    private val io: CoroutineDispatcher,
) : PaymentNotes {

    private val file = AtomicFile(file)
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())
    override val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    /** The file is there but couldn't be read: writing then would wipe what was saved, so a change reads it again first. */
    private var unreadable = false

    init {
        backgroundScope(io).launch {
            try {
                val read = read()
                unreadable = read == null
                _notes.value = read.orEmpty()
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    override suspend fun awaitLoaded() = loaded.await()

    override suspend fun save(hash: String, text: String) {
        awaitLoaded()
        val key = hash.lowercase()
        mutex.withLock {
            if (unreadable) {
                _notes.value = read() ?: throw IOException("Saved notes can't be read; not overwriting them")
                unreadable = false
            }
            val next = LinkedHashMap(_notes.value)
            next.remove(key)
            next[key] = text
            while (next.size > PaymentNotes.MAX_NOTES) next.remove(next.keys.first())
            write(next)
        }
    }

    private suspend fun read(): Map<String, String>? = withContext(io) {
        if (!file.baseFile.exists()) return@withContext emptyMap()
        runCatching { PaymentNoteCodec.decode(sealer.open(file.readFully())) }.getOrNull()
    }

    private suspend fun write(notes: Map<String, String>) {
        withContext(io) {
            val out = file.startWrite()
            try {
                out.write(sealer.seal(PaymentNoteCodec.encode(notes)))
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
        _notes.value = notes
    }
}
