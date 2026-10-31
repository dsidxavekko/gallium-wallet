package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.chain.Fiat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Theme the user picked. SYSTEM follows the device; BLACK is the dark theme with a pure black background. */
enum class ThemeMode { SYSTEM, LIGHT, DARK, BLACK }

/** Plain app preferences (nothing secret lives here). */
interface AppSettings {
    val themeMode: Flow<ThemeMode>

    suspend fun setThemeMode(mode: ThemeMode)

    /** Currency of the total balance on Home. Dollars by default. */
    val totalCurrency: Flow<Fiat>

    suspend fun setTotalCurrency(currency: Fiat)

    /** The first-transfer tutorial was finished or dismissed: Home stops offering it (Settings still can). */
    val tutorialDone: Flow<Boolean>

    suspend fun setTutorialDone(done: Boolean)
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class DataStoreAppSettings @Inject constructor(@ApplicationContext context: Context) : AppSettings {

    private val store = context.settingsStore

    override val themeMode: Flow<ThemeMode> = store.data
        .map { prefs -> prefs[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM }
        .distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[THEME] = mode.name }
    }

    override val totalCurrency: Flow<Fiat> = store.data
        .map { prefs -> prefs[CURRENCY]?.let { name -> Fiat.entries.firstOrNull { it.name == name } } ?: Fiat.USD }
        .distinctUntilChanged()

    override suspend fun setTotalCurrency(currency: Fiat) {
        store.edit { it[CURRENCY] = currency.name }
    }

    override val tutorialDone: Flow<Boolean> = store.data.map { it[TUTORIAL_DONE] ?: false }.distinctUntilChanged()

    override suspend fun setTutorialDone(done: Boolean) {
        store.edit { it[TUTORIAL_DONE] = done }
    }

    private companion object {
        val TUTORIAL_DONE = booleanPreferencesKey("tutorial_done")
        val THEME = stringPreferencesKey("theme")
        val CURRENCY = stringPreferencesKey("total_currency")
    }
}
