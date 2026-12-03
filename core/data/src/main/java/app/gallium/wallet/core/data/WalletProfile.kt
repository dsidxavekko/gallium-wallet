package app.gallium.wallet.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.inject.Inject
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
 * Where each wallet keeps its data. Every store asks here for its file, DataStore name or Keystore alias instead of
 * using a fixed one, so the two wallets never share anything that belongs to a wallet (contacts, history, notes,
 * per-wallet settings). Names for the decoy are neutral: no "decoy" in a file name or key alias.
 */
@Singleton
class ProfilePaths @Inject constructor(
    @ApplicationContext private val context: Context,
    private val active: ActiveProfile,
) {
    /** Folder of wallet files of [profile] (the active one by default); created on demand. */
    fun dir(profile: WalletProfile = active.current): File =
        File(context.noBackupFilesDir, if (profile == WalletProfile.REAL) REAL_DIR else DECOY_DIR).apply { mkdirs() }

    /** A file named [name] in the wallet folder of [profile]. */
    fun file(name: String, profile: WalletProfile = active.current): File = File(dir(profile), name)

    /** Keystore alias of [base] for [profile]. */
    fun alias(base: String, profile: WalletProfile = active.current): String = base + suffix(profile)

    /** DataStore / preferences name of [base] for [profile]. */
    fun storeName(base: String, profile: WalletProfile = active.current): String = base + suffix(profile)

    /**
     * Deletes everything that belongs to the decoy wallet: its folder, DataStore files and Keystore keys. Stores that
     * were open for the decoy in this process must not be used afterwards.
     */
    fun wipeDecoy() {
        // First let go of DataStores that were open for the decoy: they cache their contents, and would show the old
        // values (or write them back) after the files are gone.
        wipeListeners.forEach { it() }
        File(context.noBackupFilesDir, DECOY_DIR).deleteRecursively()
        File(context.filesDir, "datastore").listFiles { file -> file.name.endsWith("$DECOY_SUFFIX.preferences_pb") }
            ?.forEach { it.delete() }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        // Only this app's own keys: other libraries keep Keystore keys here too.
        keyStore.aliases().toList().filter { it.startsWith("gallium_") && it.endsWith(DECOY_SUFFIX) }.forEach(keyStore::deleteEntry)
    }

    private val wipeListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** [listener] runs at the start of [wipeDecoy], before anything is deleted. */
    internal fun onDecoyWipe(listener: () -> Unit) {
        wipeListeners += listener
    }

    private fun suffix(profile: WalletProfile) = if (profile == WalletProfile.REAL) "" else DECOY_SUFFIX

    companion object {
        const val REAL_DIR = "wallet"
        const val DECOY_DIR = "w2"
        const val DECOY_SUFFIX = "_2"
    }
}
