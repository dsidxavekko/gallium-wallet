package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * Opens preference DataStores per wallet profile. The real wallet keeps the store name it always had (so existing
 * installs need no migration); the decoy wallet's stores live inside its own vault slot ([SlotSettings]), so using the
 * decoy never creates a file. [ProfilePaths.storeName] still names them: it keys them in memory, and finds the files
 * Gallium 0.9.0 made for a decoy, which are moved into the slot.
 *
 * Each file is opened at most once per process: two live DataStore instances for one file would corrupt it.
 * Every store here only holds preferences that are cheap to lose (theme, tried actions, alert baselines, hidden
 * tokens, the widget's last number): a damaged file is replaced with empty preferences rather than failing every read,
 * because the only other way out for the person would be "Clear storage", which also deletes the wallet itself.
 * Reads follow [ActiveProfile] (they re-emit when it changes); writes go to the store of the current profile.
 */
@Singleton
class ProfileDataStores @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: ProfilePaths,
    private val active: ActiveProfile,
) {
    private val open = HashMap<String, DataStore<Preferences>>()
    private val scopes = HashMap<String, CoroutineScope>()
    /** Names of the stores opened for the decoy wallet in this process. */
    private val decoyNames = HashSet<String>()

    init {
        // After the decoy is removed its stores must not stay in memory with the old contents: a new decoy would start from them.
        paths.onDecoyWipe { forgetDecoy() }
    }

    private fun forgetDecoy() = synchronized(open) {
        val names = decoyNames.toList()
        decoyNames.clear()
        names.forEach { name ->
            open.remove(name)
            scopes.remove(name)?.cancel()
        }
    }

    /** The store named [base] of [profile] (the active one by default). */
    fun store(base: String, profile: WalletProfile = active.current): DataStore<Preferences> {
        val name = paths.storeName(base, profile)
        return synchronized(open) {
            if (profile == WalletProfile.DECOY) decoyNames += name
            open.getOrPut(name) {
                if (profile == WalletProfile.DECOY) {
                    // Inside the decoy's vault slot; a file Gallium 0.9.0 made for it is moved in and deleted.
                    paths.decoySettings().store(base, legacy = context.preferencesDataStoreFile(name))
                } else {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    scopes[name] = scope
                    PreferenceDataStoreFactory.create(
                        corruptionHandler = resetWhenDamaged(),
                        scope = scope,
                        produceFile = { context.preferencesDataStoreFile(name) },
                    )
                }
            }
        }
    }

    /** Contents of the store named [base] for the active profile; switches stores when the profile changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun data(base: String): Flow<Preferences> = active.flow.flatMapLatest { store(base, it).data.emptyOnReadError() }

    /**
     * True while the open wallet has a change that only lives in memory because its storage refused it
     * ([SlotSettings.unsaved]). The real wallet's DataStores have no such state.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val unsaved: Flow<Boolean> = active.flow.flatMapLatest { profile ->
        // The decoy may have been closed again by the time this runs: then there is nothing left to report.
        val decoy = if (profile == WalletProfile.DECOY) runCatching { paths.decoySettings() }.getOrNull() else null
        decoy?.unsaved ?: flowOf(false)
    }

    /** Edits the store named [base] of the active profile. */
    suspend fun edit(base: String, transform: suspend (MutablePreferences) -> Unit) {
        store(base).edit(transform)
    }
}

/** For a preferences store whose contents are cheap to lose: a damaged file is replaced with empty preferences. */
internal fun resetWhenDamaged() = ReplaceFileCorruptionHandler { emptyPreferences() }

/**
 * A preferences flow that shows the defaults when the file can't be read (a disk error, not damage: damage is handled
 * by [resetWhenDamaged]), instead of failing the screen that reads it.
 */
internal fun Flow<Preferences>.emptyOnReadError(): Flow<Preferences> = catch { e ->
    if (e is IOException) emit(emptyPreferences()) else throw e
}
