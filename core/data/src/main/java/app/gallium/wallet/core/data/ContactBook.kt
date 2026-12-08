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
import javax.crypto.spec.SecretKeySpec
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

/** A profile that never changes: for stores (and tests) that don't care about the decoy wallet. */
internal val NoProfile: StateFlow<WalletProfile> = MutableStateFlow(WalletProfile.REAL).asStateFlow()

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
    private val fileOf: () -> File,
    private val sealer: Sealer,
    private val now: () -> Long,
    private val io: CoroutineDispatcher,
    private val profile: StateFlow<WalletProfile> = NoProfile,
) : ContactBook {

    constructor(
        file: File,
        sealer: Sealer,
        now: () -> Long,
        io: CoroutineDispatcher,
    ) : this({ file }, sealer, now, io)

    private val mutex = Mutex()
    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    override val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    /** The wallet whose contacts are in [_contacts] now; the file and key are resolved for the active wallet on every access. */
    private var loadedFor: WalletProfile? = null

    init {
        backgroundScope(io).launch {
            profile.collect {
                // The other wallet's contacts disappear at once; the new ones are read under the lock.
                if (it != loadedFor) _contacts.value = emptyList()
                mutex.withLock { sync() }
            }
        }
    }

    /** Under [mutex]: when the active wallet changed, drops the old contacts and reads the new wallet's file. */
    private suspend fun sync() {
        val active = profile.value
        if (loadedFor == active) return
        _contacts.value = emptyList()
        val list = read()
        unreadable = list == null
        _contacts.value = sorted(list.orEmpty())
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
        val file = AtomicFile(fileOf())
        if (!file.baseFile.exists()) return@withContext emptyList()
        runCatching { ContactCodec.decode(sealer.open(file.readBounded())) }.getOrNull()
    }

    private suspend fun write(list: List<Contact>) {
        checkProfile()
        // The file and the key are picked for the wallet that is open now; the check after sealing makes sure it
        // is still the same one, so one wallet's data is never written into the other wallet's file.
        val target = fileOf()
        withContext(io) {
            val file = AtomicFile(target)
            val out = file.startWrite()
            try {
                val sealed = sealer.seal(ContactCodec.encode(list))
                checkProfile()
                out.write(sealed)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
        _contacts.value = sorted(list)
    }

    private fun sorted(list: List<Contact>) =
        list.sortedWith(compareByDescending<Contact> { it.lastUsedAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/** AES-256-GCM with a Keystore key that needs no PIN: keeps the file unreadable off the device. */
/**
 * AES-256-GCM with a key held in memory (the open decoy wallet's file key, see [DecoyStorage]). Same layout as
 * [KeystoreSealer]: version, IV, ciphertext and tag.
 */
class AesSealer(private val key: ByteArray) : Sealer {
    init {
        require(key.size == 32) { "AES-256 key expected" }
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        require(sealed.size > 1 + 12 && sealed[0] == 1.toByte()) { "Unknown format" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 1, 12))
        }
        return cipher.doFinal(sealed, 1 + 12, sealed.size - 1 - 12)
    }
}

class KeystoreSealer(private val aliasOf: () -> String) : Sealer {

    constructor(alias: String) : this({ alias })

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
        val alias = aliasOf()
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
