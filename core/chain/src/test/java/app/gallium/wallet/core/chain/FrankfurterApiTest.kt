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
        reply("""{"amount":1.0,"base":"EUR","date":"2026-10-30","rates":{"USD":1.1172}}""")
        val quote = api.eurToUsd()
        assertEquals(0, BigDecimal("1.1172").compareTo(quote.rate))
        assertEquals("2026-10-30", quote.date)
        val url = server.takeRequest().url
        assertEquals("/v1/latest", url.encodedPath)
        assertEquals("EUR", url.queryParameter("base"))
        assertEquals("USD", url.queryParameter("symbols"))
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
        reply("""{"base":"EUR","rates":{}}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.eurToUsd() } }
    }

    @Test
    fun absurdRateIsRejected() = runTest {
        reply("""{"base":"EUR","date":"2026-10-30","rates":{"USD":1117.2}}""")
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
