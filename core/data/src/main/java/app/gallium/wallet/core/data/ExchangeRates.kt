package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FxApi
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Exchange rates for showing value in dollars. Never used to work out an amount that is sent; the swap guard only compares its quote against the euro rate. */
fun interface ExchangeRates {
    /** Dollars per euro, or null when no usable rate is known (never fetched, or too old and offline). */
    suspend fun eurUsd(): BigDecimal?

    /** Units of [currency] per dollar (for currencies without a token of their own), or null when no usable rate is known. */
    suspend fun perUsd(currency: Fiat): BigDecimal? = null
}

/** A rate as stored: [fetchedAt] is wall-clock millis. */
data class CachedRate(val rate: BigDecimal, val fetchedAt: Long)

interface RateCache {
    suspend fun read(): CachedRate?
    suspend fun write(rate: CachedRate)
}

/** Per-currency rates as stored: units of the currency per dollar. */
interface LocalRateCache {
    suspend fun read(currency: Fiat): CachedRate?
    suspend fun write(currency: Fiat, rate: CachedRate)
}

/**
 * Asks the network at most once a day ([FRESH_FOR]). When the network fails, a stored rate up to [USABLE_FOR] old
 * is still used (euro rates move little day to day, and the total is marked "≈" anyway); older than that, none.
 */
class CachedExchangeRates(
    private val api: FxApi,
    private val cache: RateCache,
    private val now: () -> Long,
    private val localCache: LocalRateCache? = null,
) : ExchangeRates {
    private val mutex = Mutex()

    override suspend fun eurUsd(): BigDecimal? = mutex.withLock {
        resolve(cache.read(), { cache.write(it) }) { api.eurToUsd().rate }
    }

    override suspend fun perUsd(currency: Fiat): BigDecimal? {
        val store = localCache ?: return null
        return mutex.withLock {
            resolve(store.read(currency), { store.write(currency, it) }) { api.perUsd(currency).rate }
        }
    }

    private suspend fun resolve(
        stored: CachedRate?,
        write: suspend (CachedRate) -> Unit,
        fetch: suspend () -> BigDecimal,
    ): BigDecimal? {
        val cached = stored?.takeIf { now() - it.fetchedAt >= 0 }
        if (cached != null && now() - cached.fetchedAt < FRESH_FOR) return cached.rate
        val fetched = try {
            fetch()
        } catch (_: ChainException) {
            null
        }
        if (fetched != null) {
            write(CachedRate(fetched, now()))
            return fetched
        }
        return cached?.takeIf { now() - it.fetchedAt < USABLE_FOR }?.rate
    }

    companion object {
        const val FRESH_FOR = 24 * 60 * 60 * 1000L
        const val USABLE_FOR = 7 * FRESH_FOR
    }
}

private val Context.fxStore: DataStore<Preferences> by preferencesDataStore(name = "fx", corruptionHandler = resetWhenDamaged())

/**
 * Public market data only, so plain preferences are fine. Only a cache: a file that can't be read or written means
 * "no stored rate", never a failed screen.
 */
@Singleton
class DataStoreRateCache @Inject constructor(@ApplicationContext context: Context) : RateCache, LocalRateCache {
    private val store = context.fxStore

    private suspend fun prefs(): Preferences = store.data.emptyOnReadError().first()

    private suspend fun edit(change: (MutablePreferences) -> Unit) {
        try {
            store.edit(change)
        } catch (_: IOException) {
            // Only a cache: the rate is fetched again next time.
        }
    }

    override suspend fun read(): CachedRate? {
        val prefs = prefs()
        val rate = prefs[RATE]?.toBigDecimalOrNull() ?: return null
        val at = prefs[FETCHED_AT] ?: return null
        return CachedRate(rate, at)
    }

    override suspend fun write(rate: CachedRate) = edit {
        it[RATE] = rate.rate.toPlainString()
        it[FETCHED_AT] = rate.fetchedAt
    }

    override suspend fun read(currency: Fiat): CachedRate? {
        val prefs = prefs()
        val rate = prefs[stringPreferencesKey("usd_per_${currency.name.lowercase()}")]?.toBigDecimalOrNull() ?: return null
        val at = prefs[longPreferencesKey("usd_per_${currency.name.lowercase()}_at")] ?: return null
        return CachedRate(rate, at)
    }

    override suspend fun write(currency: Fiat, rate: CachedRate) = edit {
        it[stringPreferencesKey("usd_per_${currency.name.lowercase()}")] = rate.rate.toPlainString()
        it[longPreferencesKey("usd_per_${currency.name.lowercase()}_at")] = rate.fetchedAt
    }

    private companion object {
        val RATE = stringPreferencesKey("eur_usd")
        val FETCHED_AT = longPreferencesKey("eur_usd_at")
    }
}
