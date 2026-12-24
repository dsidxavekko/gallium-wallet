package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.Keccak256
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JsonRpcFailoverTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val third = MockWebServer()
    private var clock = 1_000_000L

    @Before
    fun start() {
        first.start()
        second.start()
        third.start()
    }

    @After
    fun stop() {
        first.close()
        second.close()
        third.close()
    }

    private fun client(vararg servers: MockWebServer, chainId: Long? = ArcNetwork.TESTNET.chainId) =
        JsonRpcClient(echoingIds(), servers.map { it.url("/").toString() }, chainId) { clock }

    private fun MockWebServer.result(json: String) = enqueue(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$json}""").build())
    private fun MockWebServer.chain(hex: String = "0x4cef52") = result("\"$hex\"")
    private fun MockWebServer.down() = enqueue(MockResponse.Builder().code(503).body("unavailable").build())
    private fun MockWebServer.refuse(message: String) =
        enqueue(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"$message"}}""").build())

    private suspend fun JsonRpcClient.balance() = (call("eth_getBalance", JsonArray(emptyList())) as JsonPrimitive).contentOrNull

    @Test
    fun staysOnTheFirstNodeWhileItWorks() = runTest {
        first.chain()
        first.result("\"0x1\"")
        first.result("\"0x2\"")
        val rpc = client(first, second)
        assertEquals("0x1", rpc.balance())
        assertEquals("0x2", rpc.balance())
        assertEquals(0, second.requestCount)
    }

    @Test
    fun movesToTheNextNodeWhenOneCannotBeUsedAndStaysThere() = runTest {
        first.down()
        second.chain()
        second.result("\"0x7\"")
        second.result("\"0x8\"")
        val rpc = client(first, second)
        assertEquals("0x7", rpc.balance())
        // The broken node is not asked again for every request.
        assertEquals("0x8", rpc.balance())
        assertEquals(1, first.requestCount)
    }

    @Test
    fun aNodeThatRefusesTheRequestIsNotReplaced() = runTest {
        first.chain()
        first.refuse("execution reverted")
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client(first, second).balance() } }
        assertTrue(error.rejectedByNode)
        assertEquals(0, second.requestCount)
    }

    @Test
    fun aNodeOnAnotherChainIsNeverUsed() = runTest {
        first.down()
        second.chain("0x1") // Ethereum mainnet
        third.chain()
        third.result("\"0x9\"")
        val rpc = client(first, second, third)
        assertEquals("0x9", rpc.balance())
        // Its answers are never taken, and it is not asked again.
        assertEquals(1, second.requestCount)
    }

    @Test
    fun whenNoNodeWorksTheErrorIsAConnectionError() = runTest {
        first.down()
        second.down()
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client(first, second).balance() } }
        assertFalse(error.rejectedByNode)
    }

    @Test
    fun theFirstNodeIsTriedAgainAfterAWhile() = runTest {
        first.down()
        second.chain()
        second.result("\"0x7\"")
        val rpc = client(first, second)
        assertEquals("0x7", rpc.balance())
        clock += 6 * 60 * 1000L
        first.chain()
        first.result("\"0x5\"")
        assertEquals("0x5", rpc.balance())
        // Back on the first node for good.
        first.result("\"0x6\"")
        assertEquals("0x6", rpc.balance())
    }

    @Test
    fun aFailedRetryOfTheFirstNodeIsNotRepeatedOnEveryCall() = runTest {
        first.down()
        second.chain()
        second.result("\"0x7\"")
        val rpc = client(first, second)
        rpc.balance()
        clock += 6 * 60 * 1000L
        first.down()
        second.result("\"0x8\"")
        second.result("\"0x9\"")
        assertEquals("0x8", rpc.balance())
        assertEquals("0x9", rpc.balance())
        assertEquals(2, first.requestCount)
    }

    private fun MockWebServer.notImported() =
        enqueue(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32014,"message":"block not imported"}}""").build())

    @Test
    fun aBlockTheNodeHasNotImportedYetIsAskedAgainAfterAMoment() = runTest {
        first.chain()
        first.notImported()
        first.result("\"0x3\"")
        val rpc = client(first, second)
        assertEquals("0x3", rpc.balance())
        // Same node, no switch.
        assertEquals(0, second.requestCount)
    }

    @Test
    fun aBlockThatStaysUnimportedIsReportedAsTheNodesAnswer() = runTest {
        first.chain()
        repeat(3) { first.notImported() }
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client(first, second).balance() } }
        assertTrue(error.rejectedByNode)
        assertEquals(-32014L, error.rpcCode)
        assertEquals(0, second.requestCount)
        // Three tries, not more: chain check + 3.
        assertEquals(4, first.requestCount)
    }

    @Test
    fun aSingleNodeAlsoRetriesAnUnimportedBlock() = runTest {
        first.notImported()
        first.result("\"0x4\"")
        assertEquals("0x4", client(first).balance())
    }

    @Test
    fun aSingleNodeBehavesAsBefore() = runTest {
        first.down()
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { client(first).balance() } }
        assertFalse(error.rejectedByNode)
    }

    @Test
    fun aTransactionThatAlreadyWentThroughIsASuccessNotAFailure() = runTest {
        val raw = byteArrayOf(0x02, 0x01, 0x05)
        val hash = Hex.encode(Keccak256.hash(raw))
        // The first node took the transaction and then lost the connection; the second one says its nonce is used.
        first.chain() // checked before use
        first.chain() // the wallet's own chain check
        first.down()
        second.chain()
        second.refuse("nonce too low")
        second.result("""{"hash":"$hash"}""")
        val rpc = ArcRpc(ArcNetwork.TESTNET, client(first, second))
        assertEquals(hash, rpc.sendRawTransaction(raw))
    }

    @Test
    fun aNonceTooLowThatIsNotOurTransactionStaysAFailure() = runTest {
        first.chain()
        first.refuse("nonce too low")
        first.result("null")
        val rpc = ArcRpc(ArcNetwork.TESTNET, client(first))
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { rpc.sendRawTransaction(byteArrayOf(0x02)) } }
        assertTrue(error.rejectedByNode)
    }

    @Test
    fun everyNetworkNamesItsFallbackNodesOverHttps() {
        listOf(ArcNetwork.TESTNET, ArcNetwork.MAINNET).forEach { network ->
            assertTrue(network.rpcUrls.size >= 3)
            assertEquals(network.rpcUrl, network.rpcUrls.first())
            assertTrue(network.rpcUrls.all { it.startsWith("https://") })
            assertEquals(network.rpcUrls.size, network.rpcUrls.toSet().size)
        }
    }

    private fun MockWebServer.cutOff() =
        enqueue(MockResponse.Builder().body("x".repeat(64 * 1024)).onResponseBody(SocketEffect.CloseSocket()).build())

    private suspend fun JsonRpcClient.failure() =
        runCatching { call("eth_sendRawTransaction", JsonArray(emptyList())) }.exceptionOrNull() as ChainException

    @Test
    fun aRefusalAfterAnUnansweredAttemptSaysItMayHaveBeenDelivered() = runTest {
        first.chain()
        first.cutOff()
        second.chain()
        second.refuse("rate limit exceeded")
        // The chain check of the first node happens before the request whose reply is lost.
        val error = client(first, second).failure()
        assertTrue(error.rejectedByNode)
        assertTrue(error.maybeDelivered)
    }

    @Test
    fun aPlainRefusalIsNotMarkedAsDelivered() = runTest {
        first.chain()
        first.refuse("insufficient funds")
        val error = client(first, second).failure()
        assertTrue(error.rejectedByNode)
        assertFalse(error.maybeDelivered)
    }

    @Test
    fun aRefusedConnectionNeverCarriedTheRequest() = runTest {
        val dead = MockWebServer().apply { start() }
        val url = dead.url("/").toString()
        dead.close()
        second.chain()
        second.refuse("insufficient funds")
        val rpc = JsonRpcClient(echoingIds(), listOf(url, second.url("/").toString()), ArcNetwork.TESTNET.chainId) { clock }
        val error = rpc.failure()
        assertTrue(error.rejectedByNode)
        assertFalse(error.maybeDelivered)
    }

    @Test
    fun aSingleNodeThatFailsMayHaveTakenTheRequest() = runTest {
        first.down()
        assertTrue(JsonRpcClient(echoingIds(), first.url("/").toString()).failure().maybeDelivered)
    }

    @Test
    fun aFailedLookupDoesNotReplaceTheRefusalOfTheSend() = runTest {
        first.chain()
        first.refuse("nonce too low")
        first.refuse("too many requests")
        val rpc = ArcRpc(ArcNetwork.TESTNET, JsonRpcClient(echoingIds(), first.url("/").toString()))
        val error = runCatching { rpc.sendRawTransaction(byteArrayOf(2)) }.exceptionOrNull() as ChainException
        assertTrue(error.message.orEmpty().contains("nonce too low"))
    }
}
