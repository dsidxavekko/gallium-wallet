package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** Money that showed up in the wallet since the last look. */
data class Received(val asset: Asset, val amount: TokenAmount)

/**
 * Tells which assets grew between two looks at the wallet. Pure, so the rules are easy to test.
 *
 * Growth below [MIN_AMOUNT] is ignored: address-poisoning dust ("0.000001") must not buzz the phone.
 * Only Circle's own assets are tracked — a junk token can't make a notification.
 */
object IncomingMoney {
    /** One cent / one cent of a euro / 0.01 USYC. */
    const val MIN_AMOUNT = "0.01"

    /** [previous] is null on the very first look: there is nothing to compare with, so nothing is reported. */
    fun detect(previous: Map<Asset, TokenAmount>?, current: Map<Asset, TokenAmount>): List<Received> {
        if (previous == null) return emptyList()
        return Asset.entries.mapNotNull { asset ->
            val now = current[asset] ?: return@mapNotNull null
            val before = previous[asset]?.units ?: BigInteger.ZERO
            val grew = now.units - before
            val min = checkNotNull(asset.parse(MIN_AMOUNT)).units
            if (grew < min) null else Received(asset, TokenAmount(grew, asset.decimals))
        }
    }
}

/** What the watcher remembers between looks. [balances] is null until the first look on this network. */
data class IncomingSnapshot(
    val balances: Map<Asset, TokenAmount>?,
    val checkedAt: Long,
    /** Last time the app was opened or closed by a person. */
    val usedAt: Long,
)

interface IncomingStore {
    suspend fun read(): IncomingSnapshot

    suspend fun saveBalances(balances: Map<Asset, TokenAmount>, now: Long)

    suspend fun markUsed(now: Long)

    /** Forget everything (alerts turned off): the next look starts from scratch and reports nothing. */
    suspend fun clear()
}

/**
 * Looks at the wallet's balances in the background and says what arrived. The phone can't be pushed to
 * (no server in v1), so this is polled.
 *
 * If the person used the app since the previous look, the change is theirs (a swap, a test transfer to
 * themselves), or it is already on the Home screen: the balances are remembered but nothing is reported.
 */
class IncomingMoneyWatcher internal constructor(
    private val vault: SeedVault,
    private val readBalances: suspend (EvmAddress) -> Map<Asset, TokenAmount>,
    private val store: IncomingStore,
    private val now: () -> Long,
) {
    @Inject constructor(vault: SeedVault, balances: AssetBalances, store: IncomingStore) :
        this(vault, balances::of, store, System::currentTimeMillis)

    /** Throws [app.gallium.wallet.core.chain.ChainException] when balances can't be read; nothing is saved then. */
    suspend fun check(): List<Received> {
        val owner = vault.address() ?: return emptyList()
        val current = readBalances(owner)
        val before = store.read()
        store.saveBalances(current, now())
        if (before.usedAt > before.checkedAt) return emptyList()
        return IncomingMoney.detect(before.balances, current)
    }

    suspend fun markAppUsed() = store.markUsed(now())
}

private val Context.incomingStore: DataStore<Preferences> by preferencesDataStore(name = "incoming")

/** One set of balances per network: testnet money must never be compared with mainnet money. */
@Singleton
class DataStoreIncomingStore @Inject constructor(
    @ApplicationContext context: Context,
    network: ArcNetwork,
) : IncomingStore {
    private val store = context.incomingStore
    private val balancesKey = stringPreferencesKey("balances_${network.chainId}")
    private val checkedKey = longPreferencesKey("checked_${network.chainId}")
    private val usedKey = longPreferencesKey("used")

    override suspend fun read(): IncomingSnapshot {
        val prefs = store.data.first()
        return IncomingSnapshot(
            balances = prefs[balancesKey]?.let(::decode),
            checkedAt = prefs[checkedKey] ?: 0L,
            usedAt = prefs[usedKey] ?: 0L,
        )
    }

    override suspend fun saveBalances(balances: Map<Asset, TokenAmount>, now: Long) {
        store.edit {
            it[balancesKey] = encode(balances)
            it[checkedKey] = now
        }
    }

    override suspend fun markUsed(now: Long) {
        store.edit { it[usedKey] = now }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        /** "USDC:123,EURC:45". Units are plain integers: no floating point anywhere. */
        internal fun encode(balances: Map<Asset, TokenAmount>): String =
            balances.entries.joinToString(",") { (asset, amount) -> "${asset.name}:${amount.units}" }

        /** Null when the text is damaged: the next look then starts from scratch rather than guess. */
        internal fun decode(text: String): Map<Asset, TokenAmount>? {
            if (text.isEmpty()) return emptyMap()
            val result = mutableMapOf<Asset, TokenAmount>()
            for (part in text.split(',')) {
                val asset = Asset.entries.firstOrNull { it.name == part.substringBefore(':') } ?: return null
                val units = part.substringAfter(':', "").toBigIntegerOrNull() ?: return null
                if (units.signum() < 0 || units.bitLength() > 256) return null
                result[asset] = TokenAmount(units, asset.decimals)
            }
            return result
        }
    }
}
