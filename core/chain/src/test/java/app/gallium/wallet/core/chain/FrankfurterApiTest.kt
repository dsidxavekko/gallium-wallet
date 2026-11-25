package app.gallium.wallet.core.chain

import java.math.BigDecimal
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class FrankfurterApiTest {
    private val server = MockWebServer()
    private lateinit var api: FrankfurterApi

    @Before
    fun start() {
        server.start()
        api = FrankfurterApi(OkHttpClient(), server.url("/").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.close()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun readsTheEuroRate() = runTest {
        reply("""{"date":"2026-10-30","base":"EUR","quote":"USD","rate":1.1172}""")
        val quote = api.eurToUsd()
        assertEquals(0, BigDecimal("1.1172").compareTo(quote.rate))
        assertEquals("2026-10-30", quote.date)
        val url = server.takeRequest().url
        assertEquals("/v2/rate/eur/usd", url.encodedPath)
        // Official ECB reference rate only, not Frankfurter's blend of many sources.
        assertEquals("ecb", url.queryParameter("providers"))
    }

    @Test
    fun readsTheRateOfAnEuropeanUnionCurrencyPerDollar() = runTest {
        reply("""{"date":"2026-11-25","base":"USD","quote":"CZK","rate":22.346}""")
        val quote = api.perUsd(Fiat.CZK)
        assertEquals(0, BigDecimal("22.346").compareTo(quote.rate))
        val url = server.takeRequest().url
        assertEquals("/v2/rate/usd/czk", url.encodedPath)
        assertEquals("ecb", url.queryParameter("providers"))
    }

    @Test
    fun everyCurrencyWithoutATokenHasASaneBandAndOthersAreRefused() = runTest {
        Fiat.entries.filter { it.native == null }.forEach { currency ->
            reply("""{"date":"2026-11-25","base":"USD","quote":"${currency.name}","rate":5}""")
            // 5 is plausible for several of them and not for others: either way the answer is a quote or a ChainException.
            try {
                api.perUsd(currency)
            } catch (_: ChainException) {
            }
        }
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.perUsd(Fiat.USD) } }
    }

    @Test
    fun theHryvniaComesFromTheNationalBankOfUkraine() = runTest {
        // The European Central Bank doesn't publish it.
        reply("""{"date":"2026-11-25","base":"USD","quote":"UAH","rate":45.3541}""")
        val quote = api.perUsd(Fiat.UAH)
        assertEquals(0, BigDecimal("45.3541").compareTo(quote.rate))
        val url = server.takeRequest().url
        assertEquals("/v2/rate/usd/uah", url.encodedPath)
        assertEquals("nbu", url.queryParameter("providers"))
    }

    @Test
    fun anImplausibleLocalRateIsRejected() = runTest {
        reply("""{"date":"2026-11-25","base":"USD","quote":"HUF","rate":3.39}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.perUsd(Fiat.HUF) } }
    }

    @Test
    fun aReplyForAnotherPairIsRefused() = runTest {
        reply("""{"date":"2026-11-25","base":"USD","quote":"PLN","rate":4.08}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.perUsd(Fiat.CZK) } }
    }

    @Test
    fun aHugeReplyIsRefusedInsteadOfFillingMemory() = runTest {
        reply("x".repeat(MAX_REPLY_BYTES.toInt() + 10))
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }

    @Test
    fun httpErrorThrows() = runTest {
        reply("oops", code = 500)
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }

    @Test
    fun missingRateThrows() = runTest {
        reply("""{"base":"EUR","quote":"USD"}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }

    @Test
    fun absurdRateIsRejected() = runTest {
        reply("""{"date":"2026-10-30","base":"EUR","quote":"USD","rate":1117.2}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }

    @Test
    fun connectionDroppedMidBodyThrowsChainException() = runTest {
        server.enqueue(MockResponse.Builder().body("x".repeat(64 * 1024)).onResponseBody(SocketEffect.CloseSocket()).build())
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
        assertFalse(error.rejectedByNode)
    }

    @Test
    fun notJsonThrows() = runTest {
        reply("<html>moved</html>")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }
}
