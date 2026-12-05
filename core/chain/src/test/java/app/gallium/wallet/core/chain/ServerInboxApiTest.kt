package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.Eip55
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class ServerInboxApiTest {
    private val server = MockWebServer()
    private lateinit var api: ServerInboxApi
    private val address = (Eip55.check("0x70997970C51812dc3A010C7d01b50e0d17dc79C8") as Eip55.Result.Valid).address

    @Before
    fun start() {
        server.start()
        api = ServerInboxApi(OkHttpClient(), server.url("/").toString())
    }

    @After
    fun stop() = server.close()

    private fun reply(code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body("{}").build())

    @Test
    fun aReportSendsTheAddressChainAndAFixedReason() {
        reply()
        runBlocking { api.reportAddress(address, 5042, ReportReason.LookAlike) }
        val request = server.takeRequest()
        assertEquals("/v1/report-address", request.url.encodedPath)
        assertEquals("""{"address":"${address.checksummed}","chainId":5042,"reason":"look_alike"}""", request.body!!.utf8())
    }

    @Test
    fun feedbackSendsOnlyTheTextAndVersion() {
        reply()
        runBlocking { api.sendFeedback("  The swap button is hard to find.  ", "0.9.5") }
        assertEquals("""{"text":"The swap button is hard to find.","appVersion":"0.9.5"}""", server.takeRequest().body!!.utf8())
        reply()
        runBlocking { api.sendFeedback("Hi", "weird version!") }
        assertEquals("""{"text":"Hi"}""", server.takeRequest().body!!.utf8())
    }

    @Test
    fun emptyOrLongFeedbackAndServerErrorsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.sendFeedback("   ", null) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.sendFeedback("x".repeat(1001), null) } }
        reply(429)
        assertThrows(ChainException::class.java) { runBlocking { api.reportAddress(address, 5042, ReportReason.Scam) } }
    }
}
