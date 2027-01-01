package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** History from real Arcscan replies for the test wallet (src/test/resources/history). */
class HistoryTest {

    private val server = MockWebServer()
    private lateinit var api: ArcscanApi
    private val network = ArcNetwork.TESTNET
    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val userWallet = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val xylo = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")

    @Before fun start() {
        server.start()
        api = ArcscanApi(OkHttpClient(), server.url("/").toString().trimEnd('/'))
    }

    @After fun stop() = server.close()

    private fun fixture(name: String) = javaClass.getResource("/history/$name")!!.readText()

    private suspend fun realHistory(): List<Activity> {
        server.enqueue(MockResponse.Builder().body(fixture("transactions.json")).build())
        server.enqueue(MockResponse.Builder().body(fixture("token-transfers.json")).build())
        return HistoryBuilder.build(owner, network, api.transactions(owner), api.tokenTransfers(owner))
    }

    /** USDC moved here from another network through Circle arrives from the zero address. */
    @Test
    fun onlyCirclesOwnNewMoneyCountsAsFromCircle() {
        fun received(from: EvmAddress, token: EvmAddress): Activity = HistoryBuilder.build(
            owner, network, emptyList(),
            listOf(ExplorerTokenTransfer("0x" + "1".repeat(64), from, owner, token, "USDC", 6, BigInteger.valueOf(1_685_232), 1_800_000_000)),
        ).single()

        assertTrue(received(Activity.NO_CONTRACT, Usdc.ERC20_ADDRESS).fromCircle)
        assertEquals(false, received(userWallet, Usdc.ERC20_ADDRESS).fromCircle)
        // Any token can be created out of nothing and call itself USDC.
        assertEquals(false, received(Activity.NO_CONTRACT, xylo).fromCircle)
    }

    @Test
    fun readsTheTestWalletsHistory() = runTest {
        val history = realHistory()
        val kinds = history.map { it.kind }

        // Two €1 EURC payments to the user's wallet, newest first, each with a fee.
        val sent = kinds.filterIsInstance<Activity.Kind.Sent>()
        assertEquals(2, sent.size)
        sent.forEach {
            assertEquals(Asset.EURC, it.money.asset)
            assertEquals("€1.00", AssetFormat.amount(Asset.EURC, it.money.amount!!))
            assertEquals(userWallet, it.to)
        }
        assertTrue(history.first().kind is Activity.Kind.Sent)
        assertTrue(history.filter { it.kind is Activity.Kind.Sent }.all { it.fee != null && !it.fee!!.isZero })

        // Unlimited USDC permissions to XyloRouter, given twice and removed twice in the app.
        val approved = kinds.filterIsInstance<Activity.Kind.Approved>()
        assertEquals(2, approved.size)
        assertTrue(approved.all { it.unlimited && it.spender == xylo && it.token.asset == Asset.USDC })
        assertEquals(2, kinds.filterIsInstance<Activity.Kind.Revoked>().count { it.spender == xylo })

        // Received: 20 EURC from the faucet and $0.15 from the user's wallet (native USDC, seen through its Transfer event).
        val received = kinds.filterIsInstance<Activity.Kind.Received>()
        assertEquals(setOf("€20.00", "$0.15"), received.map { AssetFormat.amount(it.money.asset!!, it.money.amount!!) }.toSet())
        assertEquals(userWallet, received.single { it.money.asset == Asset.USDC }.from)
        assertEquals(8, history.size)
    }

    @Test
    fun hidesZeroValueTransfersAndNeverTrustsATokensName() {
        val stranger = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
        val fake = EvmAddress("0x742b2D045D430FE718B57046645Ba33295914b69")
        val transfers = listOf(
            // Address poisoning: a zero "USDC" transfer from a look-alike.
            ExplorerTokenTransfer("0x01", stranger, owner, Usdc.ERC20_ADDRESS, "USDC", 6, BigInteger.ZERO, 300),
            // A token that calls itself EURC but isn't Circle's.
            ExplorerTokenTransfer("0x02", stranger, owner, fake, "EURC", 6, BigInteger("5000000"), 200),
        )
        val history = HistoryBuilder.build(owner, network, emptyList(), transfers)
        val received = history.single().kind as Activity.Kind.Received
        assertNull(received.money.asset)
        assertEquals("EURC", received.money.symbol)
        assertEquals(fake, received.money.token)
    }

    @Test
    fun cacheRoundTrip() = runTest {
        val history = realHistory()
        val names = mapOf(xylo to "XyloRouter")
        val (items, decodedNames) = ActivityCodec.decode(ActivityCodec.encode(history, names), network)
        assertEquals(history, items)
        assertEquals(names, decodedNames)
        assertEquals(emptyList<Activity>() to emptyMap<EvmAddress, String>(), ActivityCodec.decode("not json", network))
    }

    @Test
    fun tooManyRequestsIsReportedAsBusy() = runTest {
        server.enqueue(MockResponse.Builder().code(429).body("{}").build())
        val error = runCatching { api.transactions(owner) }.exceptionOrNull() as ChainException
        assertTrue(error.rateLimited)
    }

    @Test fun tokenNamesAndSymbolsAreStrippedOfHiddenCharacters() = runTest {
        // A right-to-left override and a zero-width space in a stranger's token: neither may reach the screen.
        val body = """[{"value":"5000000","token":{"type":"ERC-20","address_hash":"0x89B50855Aa3bE2F677cD6303Cec089B5F319D72b","name":"Moon\u202EToken\u200B","symbol":"MN\u202E","decimals":"6"}}]"""
        server.enqueue(MockResponse.Builder().body(body).build())
        val token = api.tokenBalances(owner).single()
        assertEquals("MoonToken", token.name)
        assertEquals("MN", token.symbol)
    }
}
