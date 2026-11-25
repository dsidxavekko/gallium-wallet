package app.gallium.wallet.core.chain.fuzz

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ArcRpc
import app.gallium.wallet.core.chain.ArcscanApi
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.FrankfurterApi
import app.gallium.wallet.core.chain.HistoryBuilder
import app.gallium.wallet.core.chain.OtherTokens
import app.gallium.wallet.core.chain.JsonRpcClient
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.fuzz.Fuzz
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.fail
import org.junit.Test

/**
 * The RPC node and the explorer are strangers on the internet: they can be down, buggy, or hostile. Whatever
 * they answer, the app must get either a result or a [ChainException] — never some other exception that
 * would crash a screen.
 */
class HostileServerFuzzTest {

    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val other = EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33")

    private val templates = listOf(
        """{"jsonrpc":"2.0","id":1,"result":"0x1ae9f0b172872b07a"}""",
        """{"jsonrpc":"2.0","id":1,"result":"0x"}""",
        """{"jsonrpc":"2.0","id":1,"result":{"status":"0x1","blockNumber":"0x10"}}""",
        """{"jsonrpc":"2.0","id":1,"result":{"baseFeePerGas":"0x5","number":"0x2"}}""",
        """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"Blocked address","data":"0x08c379a0"}}""",
        """{"status":"1","message":"OK","result":[{"address":"0x73742278c31a76dBb0D2587d03ef92E6E2141023","topics":["0x8c5be1e5","0x01","0x02"],"data":"0x01","blockNumber":"0x10","transactionHash":"0xab","logIndex":"0x0"}]}""",
        """{"items":[{"hash":"0xabababababababababababababababababababababababababababababababab","from":{"hash":"0x73742278c31a76dBb0D2587d03ef92E6E2141023"},"to":null,"value":"5","timestamp":"2026-11-01T10:00:00.000000Z","raw_input":"0x"}],"next_page_params":null}""",
        """{"is_contract":true,"name":"X","implementations":[{"name":"Y"}],"is_verified":true,"reputation":"scam"}""",
        """{"items":[{"transaction_hash":"0xabababababababababababababababababababababababababababababababab","from":{"hash":"0x73742278c31a76dBb0D2587d03ef92E6E2141023"},"to":{"hash":"0x9858EfFD232B4033E47d90003D41EC34EcaEda94"},"token":{"address_hash":"0x3600000000000000000000000000000000000000","symbol":"USDC","decimals":"6"},"total":{"value":"1000000"},"timestamp":"2026-11-01T10:00:00.000000Z"}]}""",
        """{"amount":1.0,"base":"EUR","date":"2026-11-11","rates":{"USD":1.08}}""",
        """[{"token":{"address_hash":"0x6b64b4BE058d33Fc37f45a92Ff7A45DA41DbF12b","decimals":"18","symbol":"MOON","type":"ERC-20"},"value":"10000000000000000000"}]""",
    )

    private val shapes = listOf("null", "[]", "{}", "\"\"", "\"0x\"", "0", "-1", "true", "1e999", "\"0x" + "f".repeat(100) + "\"", "[[[[]]]]")

    private fun hostileBody(random: Random): String = when (random.nextInt(4)) {
        0 -> Fuzz.text(random, 200)
        1 -> Fuzz.pick(random, templates)
        2 -> Fuzz.mutate(random, Fuzz.pick(random, templates))
        else -> {
            // A valid-looking reply whose fields hold the wrong kind of value.
            val template = Fuzz.pick(random, templates)
            Regex("\"[^\"]*\"|\\d+|true|false|null|\\[\\]").replace(template) { if (random.nextInt(4) == 0) Fuzz.pick(random, shapes) else it.value }
        }
    }

    /** What the fake server says next. One client for the whole test: each OkHttp client owns its own threads. */
    @Volatile private var body = ""
    @Volatile private var chainIdBody: String? = null

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val sent = Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
        val text = chainIdBody.takeIf { "eth_chainId" in sent } ?: body
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(text.toResponseBody("application/json".toMediaType()))
            .build()
    }).build()

    private inline fun <T> mustBeResultOrChainException(what: String, block: () -> T) {
        try {
            block()
        } catch (_: ChainException) {
        } catch (e: Throwable) {
            fail("$what threw ${e::class.simpleName}: ${e.message}")
        }
    }

    @Test
    fun rpcAnswersAreEitherUsableOrAChainException() = Fuzz.run("hostile-rpc", Fuzz.iterations(600)) { random ->
        body = hostileBody(random)
        chainIdBody = """{"jsonrpc":"2.0","id":1,"result":"0x4cef52"}"""
        val rpc = ArcRpc(ArcNetwork.TESTNET, JsonRpcClient(http, "http://rpc.test/"))
        val zero = TokenAmount.zero(Usdc.NATIVE_DECIMALS)
        runBlocking {
            mustBeResultOrChainException("nativeBalance") { rpc.nativeBalance(owner) }
            mustBeResultOrChainException("gasPrice") { rpc.gasPrice() }
            mustBeResultOrChainException("estimateGas") { rpc.estimateGas(owner, other, zero) }
            mustBeResultOrChainException("call") { rpc.call(other, ByteArray(4)) }
            mustBeResultOrChainException("code") { rpc.code(other) }
            mustBeResultOrChainException("storageAt") { rpc.storageAt(other, ByteArray(32)) }
            mustBeResultOrChainException("feeSuggestion") { rpc.feeSuggestion() }
            mustBeResultOrChainException("nonce") { rpc.nonce(owner) }
            mustBeResultOrChainException("sendRawTransaction") { rpc.sendRawTransaction(ByteArray(8)) }
            mustBeResultOrChainException("receiptStatus") { rpc.receiptStatus("0xab") }
        }
    }

    @Test
    fun explorerAnswersAreEitherUsableOrAChainException() = Fuzz.run("hostile-explorer", Fuzz.iterations(600)) { random ->
        body = hostileBody(random)
        chainIdBody = null
        val api = ArcscanApi(http, "http://explorer.test")
        runBlocking {
            mustBeResultOrChainException("approvalEvents") { api.approvalEvents(owner) }
            mustBeResultOrChainException("contractName") { api.contractName(other) }
            mustBeResultOrChainException("transactions") { api.transactions(owner) }
            mustBeResultOrChainException("tokenTransfers") { api.tokenTransfers(owner) }
            mustBeResultOrChainException("tokenHolders") { api.tokenHolders(other) }
            mustBeResultOrChainException("tokenBalances") { api.tokenBalances(owner) }
            mustBeResultOrChainException("isVerified") { api.isVerified(other) }
            // Further than the parser: what the screens build from the replies must not crash either.
            mustBeResultOrChainException("history") {
                val txs = api.transactions(owner)
                val transfers = runCatching { api.tokenTransfers(owner) }.getOrDefault(emptyList())
                HistoryBuilder.build(owner, ArcNetwork.TESTNET, txs, transfers)
            }
            mustBeResultOrChainException("other tokens") { OtherTokens.from(api.tokenBalances(owner), ArcNetwork.TESTNET) }
        }
    }

    @Test
    fun exchangeRateAnswersAreEitherUsableOrAChainException() = Fuzz.run("hostile-fx", Fuzz.iterations(600)) { random ->
        body = hostileBody(random)
        chainIdBody = null
        runBlocking { mustBeResultOrChainException("eurToUsd") { FrankfurterApi(http, "http://fx.test").eurToUsd() } }
        runBlocking { mustBeResultOrChainException("perUsd") { FrankfurterApi(http, "http://fx.test").perUsd(Fiat.PLN) } }
    }

    /** Numbers and hashes a broken explorer could send; each item is dropped, the rest of the list stays. */
    @Test
    fun outOfRangeExplorerValuesDropOnlyTheirItem() {
        val good = "0xabababababababababababababababababababababababababababababababab"
        val tooBig = java.math.BigInteger.ONE.shiftLeft(256).toString()
        fun tx(hash: String, value: String) =
            """{"hash":"$hash","from":{"hash":"0x73742278c31a76dBb0D2587d03ef92E6E2141023"},"to":null,"value":"$value","timestamp":"2026-11-01T10:00:00.000000Z","raw_input":"0x"}"""
        body = """{"items":[${tx(good, "5")},${tx(good, "-5")},${tx(good, tooBig)},${tx("0xab/../settings", "5")}]}"""
        chainIdBody = null
        val txs = runBlocking { ArcscanApi(http, "http://explorer.test").transactions(owner) }
        org.junit.Assert.assertEquals(1, txs.size)
        HistoryBuilder.build(owner, ArcNetwork.TESTNET, txs, emptyList())
    }

    @Test
    fun anObjectWhereTheRateShouldBeIsAChainException() {
        body = """{"date":{"x":1},"base":"EUR","quote":"USD","rate":{"value":1.08}}"""
        chainIdBody = null
        mustBeResultOrChainException("eurToUsd") { runBlocking { FrankfurterApi(http, "http://fx.test").eurToUsd() } }
    }
}
