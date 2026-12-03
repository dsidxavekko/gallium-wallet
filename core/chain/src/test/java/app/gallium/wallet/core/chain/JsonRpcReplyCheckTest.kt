package app.gallium.wallet.core.chain

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

/** A reply that is not for the request that was sent, or is not JSON-RPC 2.0, is never taken as its result. */
class JsonRpcReplyCheckTest {

    private val server = MockWebServer().apply { start() }

    @After
    fun stop() = server.close()

    private fun client() = JsonRpcClient(OkHttpClient(), server.url("/").toString())

    private fun reply(body: String) = server.enqueue(MockResponse.Builder().body(body).build())

    @Test
    fun aReplyWithAnotherIdIsRefused() = runTest {
        reply("""{"jsonrpc":"2.0","id":999,"result":"0x1"}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client().call("eth_blockNumber", JsonArray(emptyList())) } }
    }

    @Test
    fun aReplyWithoutAnIdIsRefused() = runTest {
        reply("""{"jsonrpc":"2.0","result":"0x1"}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client().call("eth_blockNumber", JsonArray(emptyList())) } }
    }

    @Test
    fun aReplyThatIsNotJsonRpc2IsRefused() = runTest {
        reply("""{"jsonrpc":"1.0","id":1,"result":"0x1"}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client().call("eth_blockNumber", JsonArray(emptyList())) } }
    }
}
