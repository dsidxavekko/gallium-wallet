package app.gallium.wallet.core.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A name the user gave an address. [lastUsedAt] (ms) puts recent recipients first. */
data class Contact(val name: String, val address: EvmAddress, val lastUsedAt: Long = 0)

sealed interface SaveContact {
    data object Saved : SaveContact

    /** Empty, or longer than [ContactRules.MAX_NAME]. */
    data object BadName : SaveContact

    /** Another address already has this name. Two "Anna"s would let a look-alike hide behind a familiar name. */
    data class NameTaken(val other: EvmAddress) : SaveContact
}

/** Local address book. Names never leave the device. */
interface ContactBook {
    /** Recent recipients first, then by name. Empty until the file is read (a few ms after start). */
    val contacts: StateFlow<List<Contact>>

    fun nameOf(address: EvmAddress): String? = contacts.value.firstOrNull { it.address == address }?.name

    /** Adds [address], or renames it if it is already saved. */
    suspend fun save(name: String, address: EvmAddress): SaveContact

    /**
     * Renames a saved contact. Null, and nothing saved, when [address] is no longer saved (deleted meanwhile): a
     * rename must never bring back a contact the person removed.
     */
    suspend fun rename(name: String, address: EvmAddress): SaveContact? =
        if (nameOf(address) == null) null else save(name, address)

    suspend fun remove(address: EvmAddress)

    /** Called after a successful send, so frequent recipients float to the top. No-op for unknown addresses. */
    suspend fun markUsed(address: EvmAddress)
}

object ContactRules {
    const val MAX_NAME = 32

    /** Trims and collapses spaces; null if nothing (or too much) is left, or it has control characters. */
    fun clean(name: String): String? {
        val cleaned = name.trim().replace(Regex("\\s+"), " ")
        // Format characters (right-to-left overrides, zero-width marks) can make a name read as another one.
        if (cleaned.isEmpty() || cleaned.length > MAX_NAME || cleaned.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
        return cleaned
    }

    /** What two names look like to the eye: letters from other alphabets that imitate Latin ones are folded together. */
    fun lookKey(name: String): String = app.gallium.wallet.core.chain.TokenRisk.lookAlikeKey(name)
}

/** Encrypts small blobs at rest. Swapped for a fake in JVM tests (the Keystore only exists on a device). */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray

    fun open(sealed: ByteArray): ByteArray
}

/** One contact per line: base64(name) address lastUsedAt. Base64 keeps any name (spaces, emoji) on one line. */
internal object ContactCodec {
    /** More lines than this are a damaged file, not a person's address book; [FileContactBook] never writes more. */
    const val MAX_LINES = 5_000

    fun encode(contacts: List<Contact>): ByteArray =
        contacts.joinToString("\n") { c ->
            Base64.getUrlEncoder().withoutPadding().encodeToString(c.name.encodeToByteArray()) + " " + c.address.checksummed + " " + c.lastUsedAt
        }.encodeToByteArray()

    /** Skips lines it can't read rather than losing the whole book. */
    fun decode(bytes: ByteArray): List<Contact> =
        bytes.decodeToString().lineSequence().take(MAX_LINES).mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size != 3) return@mapNotNull null
            runCatching {
                Contact(
                    // The same rules as when saving: a damaged file can't bring in an empty, huge or control-character name.
                    name = ContactRules.clean(Base64.getUrlDecoder().decode(parts[0]).decodeToString())!!,
                    address = EvmAddress.fromAnyCase(parts[1]),
                    lastUsedAt = parts[2].toLong(),
                )
            }.getOrNull()
        }.toList()
}

/** [ContactBook] in one encrypted file, rewritten atomically on every change. */
class FileContactBook(
    private val file: File,
    private val sealer: Sealer,
    private val now: () -> Long,
    private val io: CoroutineDispatcher,
) : ContactBook {

    private val mutex = Mutex()
    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    override val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    /** Set once the file has been looked at. */
    private var loaded = false

    init {
        backgroundScope(io).launch { mutex.withLock { sync() } }
    }

    /** Under [mutex]: reads the file, the first time. */
    private suspend fun sync() {
        if (loaded) return
        val list = read()
        unreadable = list == null
        _contacts.value = sorted(list.orEmpty())
        loaded = true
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
        _contacts.value = sorted(again)
    }

    override suspend fun save(name: String, address: EvmAddress): SaveContact {
        val clean = ContactRules.clean(name) ?: return SaveContact.BadName
        return mutex.withLock { saveLocked(clean, address, onlyExisting = false)!! }
    }

    override suspend fun rename(name: String, address: EvmAddress): SaveContact? {
        val clean = ContactRules.clean(name) ?: return SaveContact.BadName
        // Under the same lock as remove(): a delete that went first is seen here, and nothing is brought back.
        return mutex.withLock { saveLocked(clean, address, onlyExisting = true) }
    }

    /** Under [mutex]. Null when [onlyExisting] and [address] isn't saved. */
    private suspend fun saveLocked(clean: String, address: EvmAddress, onlyExisting: Boolean): SaveContact? {
        ensureReadable()
        val list = _contacts.value
        val existing = list.firstOrNull { it.address == address }
        if (existing == null && onlyExisting) return null
        list.firstOrNull { it.address != address && ContactRules.lookKey(it.name) == ContactRules.lookKey(clean) }?.let { return SaveContact.NameTaken(it.address) }
        // A file with more could not be read back in full: refuse rather than lose a contact on the next start.
        if (existing == null && list.size >= ContactCodec.MAX_LINES) throw IOException("The address book is full")
        write(list.filter { it.address != address } + Contact(clean, address, existing?.lastUsedAt ?: 0))
        return SaveContact.Saved
    }

    override suspend fun remove(address: EvmAddress) = mutex.withLock {
        ensureReadable()
        write(_contacts.value.filter { it.address != address })
    }

    override suspend fun markUsed(address: EvmAddress) = mutex.withLock {
        ensureReadable()
        val list = _contacts.value
        if (list.none { it.address == address }) return@withLock
        write(list.map { if (it.address == address) it.copy(lastUsedAt = now()) else it })
    }

    /** Null when the file exists but can't be opened. */
    private suspend fun read(): List<Contact>? = withContext(io) {
        val atomic = AtomicFile(file)
        if (!atomic.baseFile.exists()) return@withContext emptyList()
        runCatching { ContactCodec.decode(sealer.open(atomic.readBounded())) }.getOrNull()
    }

    private suspend fun write(list: List<Contact>) {
        withContext(io) {
            val atomic = AtomicFile(file)
            val out = atomic.startWrite()
            try {
                val sealed = sealer.seal(ContactCodec.encode(list))
                out.write(sealed)
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                throw e
            }
        }
        _contacts.value = sorted(list)
    }

    private fun sorted(list: List<Contact>) =
        list.sortedWith(compareByDescending<Contact> { it.lastUsedAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/** AES-256-GCM with a Keystore key that needs no PIN: keeps the file unreadable off the device. */
class KeystoreSealer(private val alias: String) : Sealer {

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        require(sealed.isNotEmpty() && sealed[0] == VERSION) { "Unknown format" }
        val iv = sealed.copyOfRange(1, 1 + IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv)) }
        return cipher.doFinal(sealed, 1 + IV_BYTES, sealed.size - 1 - IV_BYTES)
    }

    /**
     * The alias's key, created on first use. One lock for the whole process: several sealers share an alias (the
     * history of both networks), and two that both found no key would each create one, the second replacing the
     * first, so a file sealed with the first could never be opened again.
     */
    private fun key(): SecretKey = synchronized(KEY_LOCK) {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return@synchronized it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        generator.generateKey()
    }

    private companion object {
        val KEY_LOCK = Any()
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}
