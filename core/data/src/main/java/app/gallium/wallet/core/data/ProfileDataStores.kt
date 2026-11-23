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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Opens preference DataStores per wallet profile. The real wallet keeps the store name it always had (so existing
 * installs need no migration); the decoy wallet gets its own file (see [ProfilePaths.storeName]).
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

    /** The store named [base] of [profile] (the active one by default). */
    fun store(base: String, profile: WalletProfile = active.current): DataStore<Preferences> {
        val name = paths.storeName(base, profile)
        return synchronized(open) {
            open.getOrPut(name) { PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile(name) }) }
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
