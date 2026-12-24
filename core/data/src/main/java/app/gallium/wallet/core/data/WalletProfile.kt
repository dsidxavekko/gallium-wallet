package app.gallium.wallet.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.inject.Inject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which wallet the app is showing. [DECOY] is a second, completely separate wallet that opens with its own PIN
 * (for someone who is forced to unlock the app); nothing in the UI or in the data marks it as special.
 */
enum class WalletProfile { REAL, DECOY }

/**
 * The wallet that is open right now. Lives in memory only: a new process always starts as [WalletProfile.REAL],
 * and the lock screen decides which wallet opens by the PIN that was typed.
 */
@Singleton
class ActiveProfile @Inject constructor() {
    private val state = MutableStateFlow(WalletProfile.REAL)

    val flow: StateFlow<WalletProfile> = state.asStateFlow()

    val current: WalletProfile get() = state.value

    val isDecoy: Boolean get() = state.value == WalletProfile.DECOY

    fun set(profile: WalletProfile) {
        state.value = profile
    }
}

/**
 * Names and keys of the open decoy wallet's files, taken from its duress-vault session ([nameOf] is
 * `Session.blobName`, [blobKey] is `Session.blobKey`), and its slot's settings for its preferences. Kept in memory only, while the decoy is the open wallet: without
 * the decoy's PIN nobody can tell which files on disk are the decoy's, or read them.
 */
class DecoyStorage(private val nameOf: (String) -> String, blobKey: ByteArray, internal val slot: ProfileSettings) {
    private val key = blobKey.copyOf()
    private var forgotten = false

    /** Tells two sessions of the same decoy apart from two decoys, without saying anything else. */
    internal val identity: String = nameOf("gallium/decoy")

    /** The decoy's preferences, inside its own vault slot ([SlotSettings]); shared by sessions of the same decoy. */
    var settings = SlotSettings(slot)
        internal set

    /** A neutral name (32 hex characters) for the decoy's file [logical]. */
    fun name(logical: String): String = nameOf(logical)

    /** A 256-bit key for the decoy's file [logical], derived from the decoy's blob key. */
    @Synchronized
    fun keyFor(logical: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        // Never a key derived from the wiped one: a file sealed with it could not be opened again.
        check(!forgotten) { "The decoy wallet is closed" }
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal("gallium/file/$logical".encodeToByteArray())
    }

    @Synchronized
    internal fun forget() {
        forgotten = true
        key.fill(0)
    }
}

/**
 * Where each wallet keeps its data. Every store asks here for its file, DataStore name or [Sealer] instead of using a
 * fixed one, so the two wallets never share anything that belongs to a wallet (contacts, history, notes, per-wallet
 * settings).
 *
 * The real wallet keeps the names it always had: its widget, alerts and scheduled sends read them while the app is
 * locked. The decoy's files have no fixed names: they sit next to the duress vault, named and encrypted with keys
 * from the decoy's vault session ([DecoyStorage]), so they can only be found and read with the decoy's PIN.
 */
@Singleton
class ProfilePaths @Inject constructor(
    @ApplicationContext private val context: Context,
    private val active: ActiveProfile,
) {
    @Volatile
    private var decoy: DecoyStorage? = null

    /** Folder of the duress vault file; the open decoy's files live here too. */
    fun vaultDir(): File = File(context.noBackupFilesDir, VAULT_DIR).apply { mkdirs() }

    /** The duress vault file: one neutral name, the same in every install. */
    fun vaultFile(): File = File(vaultDir(), VAULT_FILE)

    /** Makes [storage] the source of the decoy's file names and keys; called before the decoy becomes the open wallet. */
    fun openDecoy(storage: DecoyStorage) {
        val previous = decoy
        // The same decoy unlocked again: keep its preferences (and the stores reading them), use the new session.
        if (previous != null && previous !== storage && previous.identity == storage.identity) {
            storage.settings = previous.settings.also { it.rebind(storage.slot) }
        }
        previous?.takeIf { it !== storage }?.forget()
        decoy = storage
    }

    /**
     * Drops the decoy's keys, preferences and stores from memory, once the real wallet is open. Its files stay; the next
     * unlock with the decoy's PIN makes them reachable again.
     */
    fun closeDecoy() {
        val storage = decoy ?: return
        wipeListeners.forEach { runCatching(it) }
        storage.forget()
        decoy = null
    }

    private fun decoyStorage(): DecoyStorage = checkNotNull(decoy) { "The decoy wallet's files are only reachable while it is open" }

    /** The open decoy's preferences, kept in its vault slot. */
    fun decoySettings(): SlotSettings = decoyStorage().settings

    /** Folder of wallet files of [profile] (the active one by default); created on demand. */
    fun dir(profile: WalletProfile = active.current): File =
        if (profile == WalletProfile.REAL) File(context.noBackupFilesDir, REAL_DIR).apply { mkdirs() } else vaultDir()

    /** A file named [name] in the wallet folder of [profile]; for the decoy the name on disk is a neutral one. */
    fun file(name: String, profile: WalletProfile = active.current): File =
        if (profile == WalletProfile.REAL) File(dir(profile), name) else File(vaultDir(), decoyStorage().name(name))

    /**
     * Seals a store's file for whichever wallet is open at the time of each call: the real wallet with the Keystore
     * key [base], the decoy with a key from its vault session.
     */
    fun sealer(base: String): Sealer = object : Sealer {
        private val keystore = KeystoreSealer(base)

        private fun current(): Sealer = if (active.isDecoy) AesSealer(decoyStorage().keyFor(base)) else keystore

        override fun seal(plain: ByteArray): ByteArray = current().seal(plain)

        override fun open(sealed: ByteArray): ByteArray = current().open(sealed)
    }

    /** DataStore / preferences name of [base] for [profile]. */
    fun storeName(base: String, profile: WalletProfile = active.current): String =
        if (profile == WalletProfile.REAL) base else decoyStorage().name("datastore/$base")

    /**
     * Deletes everything that belongs to the decoy wallet: its files next to the vault and its DataStore files (all
     * named by the vault, so: every 32-hex name), and what a decoy made by Gallium 0.8.x left. Stores that were open for
     * the decoy in this process must not be used afterwards. Best effort: each step runs even if an earlier one failed,
     * so one stuck file doesn't keep the rest on disk.
     */
    fun wipeDecoy() {
        // First let go of DataStores that were open for the decoy: they cache their contents, and would show the old
        // values (or write them back) after the files are gone.
        wipeListeners.forEach { runCatching(it) }
        decoy?.forget()
        decoy = null
        runCatching { vaultDir().listFiles { file -> BLOB_NAME.matches(file.name) }?.forEach { it.delete() } }
        runCatching {
            File(context.filesDir, "datastore").listFiles { file ->
                BLOB_NAME.matches(file.name.removeSuffix(DATASTORE_EXTENSION)) || file.name.endsWith("$LEGACY_DECOY_SUFFIX$DATASTORE_EXTENSION")
            }?.forEach { it.delete() }
        }
        runCatching { wipeLegacyDecoy() }
    }

    /** Files and Keystore keys of a decoy wallet made by Gallium 0.8.x (a "w2" folder and "_2" names). */
    fun wipeLegacyDecoy() {
        File(context.noBackupFilesDir, LEGACY_DECOY_DIR).deleteRecursively()
        File(context.filesDir, "datastore").listFiles { file -> file.name.endsWith("$LEGACY_DECOY_SUFFIX$DATASTORE_EXTENSION") }
            ?.forEach { it.delete() }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        // Only this app's own keys: other libraries keep Keystore keys here too.
        keyStore.aliases().toList().filter { it.startsWith("gallium_") && it.endsWith(LEGACY_DECOY_SUFFIX) }.forEach(keyStore::deleteEntry)
    }

    private val wipeListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** [listener] runs when the decoy is closed or wiped, before anything is deleted. */
    internal fun onDecoyWipe(listener: () -> Unit) {
        wipeListeners += listener
    }

    companion object {
        const val REAL_DIR = "wallet"
        const val VAULT_DIR = "s"
        const val VAULT_FILE = "c7"
        /** Folder and name suffix of a decoy made by Gallium 0.8.x, before the duress vault; only ever deleted now. */
        const val LEGACY_DECOY_DIR = "w2"
        const val LEGACY_DECOY_SUFFIX = "_2"
        private const val DATASTORE_EXTENSION = ".preferences_pb"
        private val BLOB_NAME = Regex("[0-9a-f]{32}")
    }
}
