package app.gallium.wallet.widget

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.gallium.wallet.core.data.ProfileDataStores
import app.gallium.wallet.core.data.WalletProfile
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

/**
 * The widget's small memory, so it can draw at once without asking the network. Holds no keys and no address.
 *
 * Always the real wallet's: the widget never shows the decoy (it is not updated while the decoy is open). Reading and
 * writing the real wallet's store even then keeps the eye button working while the decoy is open (it hides the
 * number on the home screen, instead of swapping it for the "not loaded yet" placeholder of an empty decoy store).
 */
@Singleton
class WidgetStore internal constructor(private val store: () -> DataStore<Preferences>) {

    @Inject constructor(stores: ProfileDataStores) : this({ stores.store(STORE, WalletProfile.REAL) })

    /** For [chainId]: a balance remembered on the other network is never shown as this one's. */
    fun state(chainId: Long): Flow<WidgetState> = store().data.map { prefs ->
        val current = prefs[CHAIN] == chainId
        WidgetState(
            balance = prefs[BALANCE].takeIf { current },
            updatedAt = (prefs[UPDATED_AT] ?: 0).takeIf { current } ?: 0,
            hidden = prefs[HIDDEN] ?: false,
        )
    }.distinctUntilChanged()

    suspend fun save(chainId: Long, balance: String, now: Long) {
        store().edit {
            it[CHAIN] = chainId
            it[BALANCE] = balance
            it[UPDATED_AT] = now
        }
    }

    suspend fun toggleHidden() {
        store().edit { it[HIDDEN] = !(it[HIDDEN] ?: false) }
    }

    /** Puts the dots up; [toggleHidden] (the eye) takes them down again. */
    suspend fun hide() {
        store().edit { it[HIDDEN] = true }
    }

    /**
     * Once in the life of the store, [hide]s the balance if [hide] says so. The mark that it was asked is written
     * whatever the answer: it must not tell whether there is a decoy.
     */
    suspend fun hideOnce(hide: Boolean) {
        store().edit {
            if (it[ASKED] == true) return@edit
            if (hide) it[HIDDEN] = true
            it[ASKED] = true
        }
    }

    /** The last widget was removed: nothing about the balance stays behind. The hide switch is kept. */
    suspend fun forgetBalance() {
        store().edit {
            it.remove(CHAIN)
            it.remove(BALANCE)
            it.remove(UPDATED_AT)
        }
    }

    private companion object {
        private const val STORE = "widget"
        val CHAIN = longPreferencesKey("chain")
        val BALANCE = stringPreferencesKey("balance")
        val UPDATED_AT = longPreferencesKey("updated_at")
        val HIDDEN = booleanPreferencesKey("hidden")
        val ASKED = booleanPreferencesKey("asked")
    }
}
