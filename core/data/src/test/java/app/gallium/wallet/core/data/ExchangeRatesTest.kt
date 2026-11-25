package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FxApi
import app.gallium.wallet.core.chain.FxQuote
import java.math.BigDecimal
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExchangeRatesTest {
    private val hour = 60 * 60 * 1000L
    private var clock = 1_000_000_000_000L
    private var calls = 0
    private var online = true
    private var served = BigDecimal("1.10")

    private val api = object : FxApi {
        override suspend fun eurToUsd(): FxQuote {
            calls++
            if (!online) throw ChainException("offline")
            return FxQuote(served, "2026-10-30")
        }

        override suspend fun perUsd(currency: Fiat): FxQuote {
            localCalls++
            if (!online) throw ChainException("offline")
            return FxQuote(BigDecimal("22.30"), "2026-10-30")
        }
    }

    private var localCalls = 0

    private class MemoryLocalCache : LocalRateCache {
        val stored = mutableMapOf<Fiat, CachedRate>()
        override suspend fun read(currency: Fiat) = stored[currency]
        override suspend fun write(currency: Fiat, rate: CachedRate) { stored[currency] = rate }
    }

    private class MemoryCache(var stored: CachedRate? = null) : RateCache {
        override suspend fun read() = stored
        override suspend fun write(rate: CachedRate) { stored = rate }
    }

    private val cache = MemoryCache()
    private val localCache = MemoryLocalCache()
    private val rates = CachedExchangeRates(api, cache, { clock }, localCache)

    @Test
    fun fetchesOnceAndReusesForADay() = runTest {
        assertEquals(BigDecimal("1.10"), rates.eurUsd())
        served = BigDecimal("1.20")
        clock += 23 * hour
        assertEquals(BigDecimal("1.10"), rates.eurUsd())
        assertEquals(1, calls)
    }

    @Test
    fun refreshesAfterADay() = runTest {
        rates.eurUsd()
        served = BigDecimal("1.20")
        clock += 25 * hour
        assertEquals(BigDecimal("1.20"), rates.eurUsd())
        assertEquals(2, calls)
    }

    @Test
    fun offlineUsesAStaleRateUpToAWeek() = runTest {
        rates.eurUsd()
        online = false
        clock += 6 * 24 * hour
        assertEquals(BigDecimal("1.10"), rates.eurUsd())
        clock += 2 * 24 * hour
        assertNull(rates.eurUsd())
    }

    @Test
    fun offlineAndNeverFetchedMeansNoRate() = runTest {
        online = false
        assertNull(rates.eurUsd())
    }

    @Test
    fun aRateFromTheFutureIsNotTrusted() = runTest {
        // The phone's clock was moved back: the stored rate looks newer than now.
        cache.stored = CachedRate(BigDecimal("9.99"), clock + 48 * hour)
        assertEquals(BigDecimal("1.10"), rates.eurUsd())
    }

    @Test
    fun otherCurrenciesAreCachedSeparatelyForADay() = runTest {
        assertEquals(BigDecimal("22.30"), rates.perUsd(Fiat.CZK))
        clock += 23 * hour
        assertEquals(BigDecimal("22.30"), rates.perUsd(Fiat.CZK))
        assertEquals(1, localCalls)
        // Another currency is its own request, never the first one's rate.
        rates.perUsd(Fiat.PLN)
        assertEquals(2, localCalls)
        assertEquals(setOf(Fiat.CZK, Fiat.PLN), localCache.stored.keys)
    }

    @Test
    fun otherCurrenciesUseAStaleRateOfflineUpToAWeekToo() = runTest {
        rates.perUsd(Fiat.SEK)
        online = false
        clock += 6 * 24 * hour
        assertEquals(BigDecimal("22.30"), rates.perUsd(Fiat.SEK))
        clock += 2 * 24 * hour
        assertNull(rates.perUsd(Fiat.SEK))
    }

    @Test
    fun withoutALocalCacheThereAreNoOtherCurrencies() = runTest {
        assertNull(CachedExchangeRates(api, cache, { clock }).perUsd(Fiat.CZK))
        assertEquals(0, localCalls)
    }
}
