package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ArcRpcTest {

    private val server = MockWebServer()
    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private lateinit var rpc: ArcRpc

    @Before
    fun start() {
        server.start()
        rpc = ArcRpc(ArcNetwork.TESTNET, JsonRpcClient(OkHttpClient(), server.url("/").toString()))
    }

    @After
    fun stop() = server.close()

    private fun reply(json: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(json).build())

    private fun result(hex: String) = reply("""{"jsonrpc":"2.0","id":1,"result":"$hex"}""")
    private fun chainIdOk() = result("0x4cef52")

    private fun takeJson() = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject

    @Test
    fun balanceIsNativeUsdcWith18Decimals() = runTest {
        chainIdOk()
        result("0x1ae9f0b172872b07a") // 31029532151696765050
        val balance = rpc.nativeBalance(address)
        assertEquals(TokenAmount(BigInteger("31029532151696765050"), 18), balance)

        assertEquals("eth_chainId", takeJson()["method"]!!.jsonPrimitive.content)
        val call = takeJson()
        assertEquals("eth_getBalance", call["method"]!!.jsonPrimitive.content)
        val params = call["params"]!!.jsonArray
        assertEquals(address.checksummed, params[0].jsonPrimitive.content)
        assertEquals("latest", params[1].jsonPrimitive.content)
    }

    @Test
    fun chainIdIsCheckedOnlyOnce() = runTest {
        chainIdOk()
        result("0x5017ff700")
        result("0x5017ff700")
        assertEquals(BigInteger.valueOf(21_500_000_000), rpc.gasPrice())
        rpc.gasPrice()
        assertEquals(3, server.requestCount)
    }

    @Test
    fun wrongChainIsRefused() = runTest {
        result("0x1") // Ethereum mainnet
        expectChainError { rpc.nativeBalance(address) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun rpcErrorBecomesChainException() = runTest {
        chainIdOk()
        reply("""{"jsonrpc":"2.0","id":2,"error":{"code":-32000,"message":"execution reverted"}}""")
        expectChainError { rpc.gasPrice() }
    }

    @Test
    fun httpErrorBecomesChainException() = runTest {
        reply("busy", code = 503)
        expectChainError { rpc.gasPrice() }
    }

    @Test
    fun garbageBecomesChainException() = runTest {
        chainIdOk()
        reply("<html>")
        expectChainError { rpc.gasPrice() }
    }

    @Test
    fun nonHexResultIsRejected() = runTest {
        chainIdOk()
        reply("""{"jsonrpc":"2.0","id":2,"result":12345}""")
        expectChainError { rpc.gasPrice() }
    }

    @Test
    fun estimateGasSendsValueAsHex() = runTest {
        chainIdOk()
        result("0x5208")
        val gas = rpc.estimateGas(address, Usdc.ERC20_ADDRESS, TokenAmount(BigInteger.TEN.pow(18), 18))
        assertEquals(BigInteger.valueOf(21_000), gas)
        takeJson()
        val tx = takeJson()["params"]!!.jsonArray[0].jsonObject
        assertEquals("0xde0b6b3a7640000", tx["value"]!!.jsonPrimitive.content)
        assertTrue("data" !in tx)
    }

    @Test(expected = IllegalArgumentException::class)
    fun estimateGasRefusesErc20Units() = runTest {
        rpc.estimateGas(address, address, TokenAmount(BigInteger.ONE, 6))
    }

    private suspend fun expectChainError(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected ChainException")
        } catch (_: ChainException) {
        }
    }
}
