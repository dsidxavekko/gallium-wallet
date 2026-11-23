package app.gallium.wallet.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.gallium.wallet.core.crypto.EvmAddress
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

/** Kept in plain preferences: which public token contracts are hidden isn't secret. Separate for each wallet. */
@Singleton
class DataStoreTokenVisibility @Inject constructor(private val stores: ProfileDataStores) : TokenVisibility {

    override val choices: Flow<TokenChoices> = stores.data(STORE)
        .map { prefs -> TokenChoices(addresses(prefs[HIDDEN]), addresses(prefs[SHOWN])) }
        .distinctUntilChanged()

    override suspend fun setHidden(token: EvmAddress, hidden: Boolean) {
        stores.edit(STORE) { prefs ->
            val key = token.checksummed
            val (add, remove) = if (hidden) HIDDEN to SHOWN else SHOWN to HIDDEN
            prefs[add] = prefs[add].orEmpty() + key
            prefs[remove] = prefs[remove].orEmpty() - key
        }
    }

    private fun addresses(texts: Set<String>?): Set<EvmAddress> =
        texts.orEmpty().mapNotNull { runCatching { EvmAddress.fromAnyCase(it) }.getOrNull() }.toSet()

    private companion object {
        const val STORE = "tokens"
        val HIDDEN = stringSetPreferencesKey("hidden")
        val SHOWN = stringSetPreferencesKey("shown")
    }
}
