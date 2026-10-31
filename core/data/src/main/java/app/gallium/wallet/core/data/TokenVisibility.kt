package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.crypto.EvmAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The user's own choices about the asset list: tokens hidden by hand, and junk brought back by hand. */
data class TokenChoices(val hidden: Set<EvmAddress> = emptySet(), val shown: Set<EvmAddress> = emptySet())

interface TokenVisibility {
    val choices: Flow<TokenChoices>

    /** Hide [token] from the asset list, or show it even if it looks like junk. Each choice replaces the other. */
    suspend fun setHidden(token: EvmAddress, hidden: Boolean)
}

private val Context.tokenStore: DataStore<Preferences> by preferencesDataStore(name = "tokens")

/** Kept in plain preferences: which public token contracts are hidden isn't secret. */
@Singleton
class DataStoreTokenVisibility @Inject constructor(@ApplicationContext context: Context) : TokenVisibility {

    private val store = context.tokenStore

    override val choices: Flow<TokenChoices> = store.data
        .map { prefs -> TokenChoices(addresses(prefs[HIDDEN]), addresses(prefs[SHOWN])) }
        .distinctUntilChanged()

    override suspend fun setHidden(token: EvmAddress, hidden: Boolean) {
        store.edit { prefs ->
            val key = token.checksummed
            val (add, remove) = if (hidden) HIDDEN to SHOWN else SHOWN to HIDDEN
            prefs[add] = prefs[add].orEmpty() + key
            prefs[remove] = prefs[remove].orEmpty() - key
        }
    }

    private fun addresses(texts: Set<String>?): Set<EvmAddress> =
        texts.orEmpty().mapNotNull { runCatching { EvmAddress.fromAnyCase(it) }.getOrNull() }.toSet()

    private companion object {
        val HIDDEN = stringSetPreferencesKey("hidden")
        val SHOWN = stringSetPreferencesKey("shown")
    }
}
