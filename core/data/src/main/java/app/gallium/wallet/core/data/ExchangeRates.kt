package app.gallium.wallet.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.FxApi
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Exchange rates for showing value in dollars. Never used for amounts that are sent. */
fun interface ExchangeRates {
    /** Dollars per euro, or null when no usable rate is known (never fetched, or too old and offline). */
    suspend fun eurUsd(): BigDecimal?
}

/** A rate as stored: [fetchedAt] is wall-clock millis. */
data class CachedRate(val rate: BigDecimal, val fetchedAt: Long)

interface RateCache {
    suspend fun read(): CachedRate?
    suspend fun write(rate: CachedRate)
}

/**
 * Asks the network at most once a day ([FRESH_FOR]). When the network fails, a stored rate up to [USABLE_FOR] old
 * is still used (euro rates move little day to day, and the total is marked "≈" anyway); older than that, none.
 */
class CachedExchangeRates(
    private val api: FxApi,
    private val cache: RateCache,
    private val now: () -> Long,
) : ExchangeRates {
    private val mutex = Mutex()

    override suspend fun eurUsd(): BigDecimal? = mutex.withLock {
        val cached = cache.read()?.takeIf { now() - it.fetchedAt >= 0 }
        if (cached != null && now() - cached.fetchedAt < FRESH_FOR) return cached.rate
        val fetched = try {
            api.eurToUsd().rate
        } catch (_: ChainException) {
            null
        }
        if (fetched != null) {
            cache.write(CachedRate(fetched, now()))
            return fetched
        }
        return cached?.takeIf { now() - it.fetchedAt < USABLE_FOR }?.rate
    }

    companion object {
        const val FRESH_FOR = 24 * 60 * 60 * 1000L
        const val USABLE_FOR = 7 * FRESH_FOR
    }
}

private val Context.fxStore: DataStore<Preferences> by preferencesDataStore(name = "fx")

/** Public market data only, so plain preferences are fine. */
@Singleton
class DataStoreRateCache @Inject constructor(@ApplicationContext context: Context) : RateCache {
    private val store = context.fxStore

    override suspend fun read(): CachedRate? {
        val prefs = store.data.first()
        val rate = prefs[RATE]?.toBigDecimalOrNull() ?: return null
        val at = prefs[FETCHED_AT] ?: return null
        return CachedRate(rate, at)
    }

    override suspend fun write(rate: CachedRate) {
        store.edit {
            it[RATE] = rate.rate.toPlainString()
            it[FETCHED_AT] = rate.fetchedAt
        }
    }

    private companion object {
        val RATE = stringPreferencesKey("eur_usd")
        val FETCHED_AT = longPreferencesKey("eur_usd_at")
    }
}
