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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/**
 * The app's preference DataStores by name. Each file is opened at most once per process: two live DataStore instances
 * for one file would corrupt it.
 *
 * Every store here only holds preferences that are cheap to lose (theme, tried actions, alert baselines, hidden
 * tokens, the widget's last number): a damaged file is replaced with empty preferences rather than failing every read,
 * because the only other way out for the person would be "Clear storage", which also deletes the wallet itself.
 */
@Singleton
class PreferenceStores @Inject constructor(@ApplicationContext private val context: Context) {
    private val open = HashMap<String, DataStore<Preferences>>()

    fun store(name: String): DataStore<Preferences> = synchronized(open) {
        open.getOrPut(name) {
            PreferenceDataStoreFactory.create(corruptionHandler = resetWhenDamaged()) { context.preferencesDataStoreFile(name) }
        }
    }

    /** Contents of the store [name]; the defaults when it can't be read. */
    fun data(name: String): Flow<Preferences> = store(name).data.emptyOnReadError()

    suspend fun edit(name: String, transform: suspend (MutablePreferences) -> Unit) {
        store(name).edit(transform)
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
