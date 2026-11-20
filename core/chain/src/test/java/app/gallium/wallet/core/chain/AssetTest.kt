package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssetTest {

    private val owner = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val network = ArcNetwork.TESTNET

    @Test
    fun parsesTypedAmountsIntoEachAssetsUnits() {
        // USDC is the native balance: 18 decimals.
        assertEquals(TokenAmount(BigInteger("12500000000000000000"), 18), Asset.USDC.parse("12.5"))
        assertEquals(TokenAmount(BigInteger("12500000"), 6), Asset.EURC.parse("12.5"))
        assertEquals(TokenAmount(BigInteger.ONE, 6), Asset.USYC.parse("0.000001"))
        // More than 6 decimals is refused, not rounded.
        assertNull(Asset.EURC.parse("0.0000001"))
        assertNull(Asset.USDC.parse("1.0000001"))
        assertNull(Asset.EURC.parse("abc"))
    }

    @Test
    fun plainTextCutsToSixDecimals() {
        assertEquals("12.5", Asset.EURC.plainText(TokenAmount(BigInteger("12500000"), 6)))
        assertEquals("0.123456", Asset.USDC.plainText(TokenAmount(BigInteger("123456789000000000"), 18)))
    }

    @Test
    fun formatsEachAssetInItsOwnMoney() {
        assertEquals("$1,284.50", AssetFormat.balance(Asset.USDC, Asset.USDC.parse("1284.509")!!))
        assertEquals("€250.00", AssetFormat.balance(Asset.EURC, Asset.EURC.parse("250")!!))
        assertEquals("€0.99", AssetFormat.balance(Asset.EURC, Asset.EURC.parse("0.999999")!!))
        assertEquals("1,000.12 USYC", AssetFormat.balance(Asset.USYC, Asset.USYC.parse("1000.129")!!))

        assertEquals("€25.00", AssetFormat.amount(Asset.EURC, Asset.EURC.parse("25")!!))
        assertEquals("€0.000001", AssetFormat.amount(Asset.EURC, Asset.EURC.parse("0.000001")!!))
        assertEquals("12.345 USYC", AssetFormat.amount(Asset.USYC, Asset.USYC.parse("12.345")!!))
        // USDC keeps the dollar rules, including 6-decimal ERC-20 amounts from token events.
        assertEquals("$25.00", AssetFormat.amount(Asset.USDC, TokenAmount(BigInteger("25000000"), 6)))
    }

    @Test
    fun onlyCirclesOwnContractsAreAssets() {
        assertEquals(Asset.EURC, network.assetOf(EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a")))
        assertEquals(Asset.USYC, network.assetOf(EvmAddress("0xe9185F0c5F296Ed1797AaE4238D26CCaBEadb86C")))
        assertEquals(Asset.USDC, network.assetOf(Usdc.ERC20_ADDRESS))
        // Look-alikes with the same symbol on the explorer.
        assertNull(network.assetOf(EvmAddress("0x742b2D045D430FE718B57046645Ba33295914b69")))
        assertNull(network.assetOf(EvmAddress("0x825Ae482558415310C71B7E03d2BbBe409345903")))
    }

    @Test
    fun mainnetKnowsItsOwnOfficialContracts() {
        val mainnet = ArcNetwork.MAINNET
        // docs.arc.io → Contract addresses (Mainnet tab), also read back from the node.
        assertEquals(Asset.EURC, mainnet.assetOf(EvmAddress("0xbEf5f6d51CB62b58e6A8f77868681825C6fe21c1")))
        assertEquals(Asset.USYC, mainnet.assetOf(EvmAddress("0x8a5D989Bbb96929F689B0200f435f53dA42bF490")))
        assertEquals(Asset.USDC, mainnet.assetOf(Usdc.ERC20_ADDRESS))
        // A token that is official on testnet is a look-alike on mainnet, and the other way round.
        assertNull(mainnet.assetOf(ArcNetwork.TESTNET.eurc))
        assertNull(ArcNetwork.TESTNET.assetOf(mainnet.usyc))
        assertEquals(5_042L, mainnet.chainId)
        assertEquals(false, mainnet.isTestnet)
        // Open on mainnet only when the build points at the user's server.
        assertEquals(GalliumServer.isConfigured, mainnet.explorerApiAvailable)
        assertNull(mainnet.faucetUrl)
    }

    @Test
    fun findsANetworkByChainId() {
        assertEquals(ArcNetwork.TESTNET, ArcNetwork.byChainId(5_042_002))
        assertEquals(ArcNetwork.MAINNET, ArcNetwork.byChainId(5_042))
        assertNull(ArcNetwork.byChainId(1))
    }

    @Test
    fun unavailableExplorerFailsAtOnceWithoutARequest() = runTest {
        val failure = runCatching { UnavailableExplorerApi.transactions(owner) }.exceptionOrNull()
        assertEquals(true, failure is ChainException)
        assertEquals(false, (failure as ChainException).rateLimited)
    }

    @Test
    fun readsEveryBalance() = runTest {
        val rpc = Rpc(native = Asset.USDC.parse("3")!!, tokens = mapOf(network.eurc to BigInteger("250000000")))
        val balances = AssetBalances(rpc).of(owner)
        assertEquals(Asset.USDC.parse("3"), balances[Asset.USDC])
        assertEquals(Asset.EURC.parse("250"), balances[Asset.EURC])
        assertEquals(Asset.USYC.zero(), balances[Asset.USYC])
    }

    @Test
    fun tokenTransferGoesThroughTheContractAndCarriesNoUsdc() = runTest {
        val amount = Asset.EURC.parse("25")!!
        val quote = TransactionPlanner(Rpc()).quoteTransfer(owner, to, Asset.EURC, amount)
        assertEquals(network.eurc, quote.to)
        assertEquals(TokenAmount.zero(18), quote.value)
        assertArrayEquals(Erc20.transfer(to, BigInteger("25000000")), quote.data)

        val usdc = TransactionPlanner(Rpc()).quoteTransfer(owner, to, Asset.USDC, Asset.USDC.parse("1")!!)
        assertEquals(to, usdc.to)
        assertEquals(0, usdc.data.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAmountsInTheWrongUnits() = runTest {
        TransactionPlanner(Rpc()).quoteTransfer(owner, to, Asset.EURC, Asset.USDC.parse("1")!!)
    }

    private class Rpc(
        private val native: TokenAmount = TokenAmount.zero(18),
        private val tokens: Map<EvmAddress, BigInteger> = emptyMap(),
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress) = native
        override suspend fun gasPrice(): BigInteger = BigInteger.ZERO
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray) =
            BigInteger.valueOf(if (data.isEmpty()) 21_000 else 40_000)
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?) =
            Abi.word(tokens[to] ?: BigInteger.ZERO)
        override suspend fun feeSuggestion() = FeeSuggestion(BigInteger.TEN.pow(9), BigInteger.ONE)
        override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.ONE
        override suspend fun sendRawTransaction(raw: ByteArray) = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
    }
}
