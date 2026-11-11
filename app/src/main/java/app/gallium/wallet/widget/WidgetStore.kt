package app.gallium.wallet.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What the widget last showed. [balance] is ready-made text ("$1,563.80"), null until the first successful
 * look at the chain; [updatedAt] is when that was (epoch milliseconds). [hidden] shows dots instead.
 */
data class WidgetState(val balance: String? = null, val updatedAt: Long = 0, val hidden: Boolean = false)

private val Context.widgetStore: DataStore<Preferences> by preferencesDataStore(name = "widget")

/** The widget's small memory, so it can draw at once without asking the network. Holds no keys and no address. */
@Singleton
class WidgetStore @Inject constructor(@ApplicationContext context: Context) {

    private val store = context.widgetStore

    /** For [chainId]: a balance remembered on the other network is never shown as this one's. */
    fun state(chainId: Long): Flow<WidgetState> = store.data.map { prefs ->
        val current = prefs[CHAIN] == chainId
        WidgetState(
            balance = prefs[BALANCE].takeIf { current },
            updatedAt = (prefs[UPDATED_AT] ?: 0).takeIf { current } ?: 0,
            hidden = prefs[HIDDEN] ?: false,
        )
    }.distinctUntilChanged()

    suspend fun save(chainId: Long, balance: String, now: Long) {
        store.edit {
            it[CHAIN] = chainId
            it[BALANCE] = balance
            it[UPDATED_AT] = now
        }
    }

    suspend fun toggleHidden() {
        store.edit { it[HIDDEN] = !(it[HIDDEN] ?: false) }
    }

    /** The last widget was removed: nothing about the balance stays behind. The hide switch is kept. */
    suspend fun forgetBalance() {
        store.edit {
            it.remove(CHAIN)
            it.remove(BALANCE)
            it.remove(UPDATED_AT)
        }
    }

    private companion object {
        val CHAIN = longPreferencesKey("chain")
        val BALANCE = stringPreferencesKey("balance")
        val UPDATED_AT = longPreferencesKey("updated_at")
        val HIDDEN = booleanPreferencesKey("hidden")
    }
}
