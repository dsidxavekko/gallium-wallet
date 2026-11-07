package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Counts the payments this app sends, so a look at the wallet can tell them from transactions made elsewhere
 * (see [SuspiciousActivity]). Nothing about the payments is kept: not the amount, not the recipient.
 */
fun interface OwnTransactions {
    /** Called once for each transaction the node accepted from this app. */
    suspend fun recordSent()
}

/** What the last look at the wallet saw, apart from the balances ([IncomingStore] keeps those). */
data class WatchMemory(
    val nonce: BigInteger?,
    /** The value of [WatchStore.ownSent] at that look. */
    val ownSent: Long,
    val permissions: Set<PermissionKey>?,
)

interface WatchStore : OwnTransactions {
    suspend fun read(): WatchMemory

    /** How many payments this app has sent so far (on this network). */
    suspend fun ownSent(): Long

    suspend fun save(nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?)

    /** Forget everything (alerts turned off): the next look starts from scratch and reports nothing. */
    suspend fun clear()
}

private val Context.watchStore: DataStore<Preferences> by preferencesDataStore(name = "watch")

/** One memory per network: testnet must never be compared with mainnet. */
@Singleton
class DataStoreWatchStore @Inject constructor(
    @ApplicationContext context: Context,
    network: ArcNetwork,
) : WatchStore {
    private val store = context.watchStore
    private val nonceKey = stringPreferencesKey("nonce_${network.chainId}")
    private val ownAtLookKey = longPreferencesKey("own_at_look_${network.chainId}")
    private val permissionsKey = stringPreferencesKey("permissions_${network.chainId}")
    private val ownSentKey = longPreferencesKey("own_sent_${network.chainId}")

    override suspend fun read(): WatchMemory {
        val prefs = store.data.first()
        return WatchMemory(
            nonce = prefs[nonceKey]?.let(::decodeNonce),
            ownSent = prefs[ownAtLookKey] ?: 0L,
            permissions = prefs[permissionsKey]?.let(::decodePermissions),
        )
    }

    override suspend fun ownSent(): Long = store.data.first()[ownSentKey] ?: 0L

    override suspend fun recordSent() {
        store.edit { it[ownSentKey] = (it[ownSentKey] ?: 0L) + 1 }
    }

    override suspend fun save(nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?) {
        store.edit {
            it[nonceKey] = nonce.toString()
            it[ownAtLookKey] = ownSent
            if (permissions == null) it.remove(permissionsKey) else it[permissionsKey] = encodePermissions(permissions)
        }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        /** A transaction count is a uint64 on every EVM node. */
        private const val MAX_NONCE_BITS = 64

        /** Null when the text is damaged: the next look then starts from scratch rather than guess. */
        internal fun decodeNonce(text: String): BigInteger? =
            text.toBigIntegerOrNull()?.takeIf { it.signum() >= 0 && it.bitLength() <= MAX_NONCE_BITS }

        /** "token:spender:U,token:spender:L". Unlimited is U, limited is L. An empty set is an empty text. */
        internal fun encodePermissions(permissions: Set<PermissionKey>): String =
            permissions.joinToString(",") { "${it.token.checksummed}:${it.spender.checksummed}:${if (it.unlimited) 'U' else 'L'}" }

        /** Null when the text is damaged, so the next look starts from scratch rather than guess. */
        internal fun decodePermissions(text: String): Set<PermissionKey>? {
            if (text.isEmpty()) return emptySet()
            val result = mutableSetOf<PermissionKey>()
            for (part in text.split(',')) {
                val fields = part.split(':')
                if (fields.size != 3) return null
                val unlimited = when (fields[2]) {
                    "U" -> true
                    "L" -> false
                    else -> return null
                }
                val token = address(fields[0]) ?: return null
                val spender = address(fields[1]) ?: return null
                result += PermissionKey(token, spender, unlimited)
            }
            return result
        }

        private fun address(text: String): EvmAddress? =
            try {
                EvmAddress.fromAnyCase(text)
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
