package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Opens preference DataStores per wallet profile. The real wallet keeps the store name it always had (so existing
 * installs need no migration); the decoy wallet gets its own file, named by its vault session (see
 * [ProfilePaths.storeName]).
 *
 * Each file is opened at most once per process: two live DataStore instances for one file would corrupt it.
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
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scopes[name] = scope
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { context.preferencesDataStoreFile(name) })
            }
        }
    }

    /** Contents of the store named [base] for the active profile; switches stores when the profile changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun data(base: String): Flow<Preferences> = active.flow.flatMapLatest { store(base, it).data }

    /** Edits the store named [base] of the active profile. */
    suspend fun edit(base: String, transform: suspend (MutablePreferences) -> Unit) {
        store(base).edit(transform)
    }
}
