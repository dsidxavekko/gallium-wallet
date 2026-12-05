package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AddressRiskApiTest {
    private val server = MockWebServer()
    private lateinit var api: ServerAddressRiskApi
    private val address: EvmAddress =
        (Eip55.check("0x70997970C51812dc3A010C7d01b50e0d17dc79C8") as Eip55.Result.Valid).address

    @Before
    fun start() {
        server.start()
        api = ServerAddressRiskApi(OkHttpClient(), server.url("/").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.close()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun check() = runBlocking { api.check(address, 5042002) }

    @Test
    fun sendsOnlyTheAddressAndTheChain() {
        reply("""{"level":"green","summary":"Looks fine."}""")
        check()
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/address-risk", request.url.encodedPath)
        val body = request.body!!.utf8()
        assertEquals("""{"address":"${address.checksummed}","chainId":5042002}""", body)
    }

    @Test
    fun aSpenderCheckSaysSo() {
        reply("""{"level":"green","summary":"Looks fine."}""")
        runBlocking { api.check(address, 5042002, AddressRole.Spender) }
        assertEquals(
            """{"address":"${address.checksummed}","chainId":5042002,"role":"spender"}""",
            server.takeRequest().body!!.utf8(),
        )
    }

    @Test
    fun readsEachColour() {
        reply("""{"level":"green","summary":"A."}""")
        assertEquals(RiskLevel.Green, check().level)
        reply("""{"level":"yellow","summary":"B."}""")
        assertEquals(RiskLevel.Yellow, check().level)
        reply("""{"level":"red","summary":"C."}""")
        val red = check()
        assertEquals(RiskLevel.Red, red.level)
        assertEquals("C.", red.summary)
    }

    @Test
    fun unknownColourIsABrokenReplyNeverGreen() {
        for (body in listOf("""{"level":"purple","summary":"x"}""", """{"summary":"x"}""", """{"level":null}""", """{"level":["green"]}""")) {
            reply(body)
            assertThrows(ChainException::class.java) { check() }
        }
    }

    @Test
    fun malformedRepliesThrow() {
        for (body in listOf("not json", "[]", "\"green\"", "")) {
            reply(body)
            assertThrows(ChainException::class.java) { check() }
        }
    }

    @Test
    fun httpErrorThrows() {
        reply("oops", code = 500)
        assertThrows(ChainException::class.java) { check() }
        reply("""{"error":"Bad request"}""", code = 400)
        assertThrows(ChainException::class.java) { check() }
    }

    @Test
    fun summaryWithALinkIsDroppedButTheColourStays() {
        reply("""{"level":"red","summary":"Visit claim-usdc.xyz to fix this."}""")
        val risk = check()
        assertEquals(RiskLevel.Red, risk.level)
        assertNull(risk.summary)
    }

    @Test
    fun summaryIsCleanedAndCut() {
        reply("""{"level":"yellow","summary":"${"word ".repeat(100)}"}""")
        val summary = check().summary!!
        assertTrue(summary.length <= 200)
        reply("""{"level":"yellow","summary":"Careful‮ now"}""")
        assertFalse('‮' in check().summary!!)
    }

    @Test
    fun noServerMeansNoCheck() {
        assertFalse(UnavailableAddressRiskApi.isAvailable)
        assertThrows(ChainException::class.java) { runBlocking { UnavailableAddressRiskApi.check(address, 1) } }
    }
}
