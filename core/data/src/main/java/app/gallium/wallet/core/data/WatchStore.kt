package app.gallium.wallet.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.IOException
import java.math.BigInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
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

/**
 * Reads and writes name the wallet they belong to, so a look that straddles an unlock of the other wallet never
 * writes one wallet's memory into the other's. Only [recordSent] goes to the open wallet: that is the one paying.
 */
interface WatchStore : OwnTransactions {
    suspend fun read(profile: WalletProfile): WatchMemory

    /** How many payments this app has sent so far from [profile] (on this network). */
    suspend fun ownSent(profile: WalletProfile): Long

    suspend fun save(profile: WalletProfile, nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?)

    /** Forget everything (alerts turned off): the next look starts from scratch and reports nothing. */
    suspend fun clear(profile: WalletProfile)
}

/** One memory per network (testnet must never be compared with mainnet) and per wallet profile. */
@Singleton
class DataStoreWatchStore @Inject constructor(
    private val stores: ProfileDataStores,
    network: ArcNetwork,
) : WatchStore {
    private val nonceKey = stringPreferencesKey("nonce_${network.chainId}")
    private val ownAtLookKey = longPreferencesKey("own_at_look_${network.chainId}")
    private val permissionsKey = stringPreferencesKey("permissions_${network.chainId}")
    private val ownSentKey = longPreferencesKey("own_sent_${network.chainId}")

    override suspend fun read(profile: WalletProfile): WatchMemory {
        val prefs = stores.store(STORE, profile).data.first()
        return WatchMemory(
            nonce = prefs[nonceKey]?.let(::decodeNonce),
            ownSent = prefs[ownAtLookKey] ?: 0L,
            permissions = prefs[permissionsKey]?.let(::decodePermissions),
        )
    }

    override suspend fun ownSent(profile: WalletProfile): Long = stores.store(STORE, profile).data.first()[ownSentKey] ?: 0L

    /**
     * A missed count would make the next look call this very payment "not from this app", so a failed write is
     * tried again a few times before giving up (the caller then only loses that one alert's accuracy).
     */
    override suspend fun recordSent() {
        val store = stores.store(STORE)
        var attempt = 1
        while (true) {
            try {
                store.edit { it[ownSentKey] = (it[ownSentKey] ?: 0L) + 1 }
                return
            } catch (e: IOException) {
                if (attempt >= RECORD_ATTEMPTS) throw e
                attempt++
                delay(RECORD_RETRY_MILLIS)
            }
        }
    }

    override suspend fun save(profile: WalletProfile, nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?) {
        stores.store(STORE, profile).edit {
            it[nonceKey] = nonce.toString()
            it[ownAtLookKey] = ownSent
            if (permissions == null) it.remove(permissionsKey) else it[permissionsKey] = encodePermissions(permissions)
        }
    }

    override suspend fun clear(profile: WalletProfile) {
        stores.store(STORE, profile).edit { it.clear() }
    }

    companion object {
        private const val STORE = "watch"
        private const val RECORD_ATTEMPTS = 3
        private const val RECORD_RETRY_MILLIS = 100L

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
