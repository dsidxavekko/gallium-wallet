package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Talks to the real Arc testnet. Off by default; run with -ParcLive. */
class ArcRpcLiveTest {

    private val rpc = ArcRpc(ArcNetwork.TESTNET, JsonRpcClient(OkHttpClient(), ArcNetwork.TESTNET.rpcUrl))

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("arc.live") == "true")

    @Test
    fun readsBalanceAndGasPrice() = runTest {
        // The USDC system contract itself holds native USDC on testnet.
        val balance = rpc.nativeBalance(Usdc.ERC20_ADDRESS)
        assertEquals(Usdc.NATIVE_DECIMALS, balance.decimals)
        assertTrue(rpc.gasPrice() > BigInteger.ZERO)
    }

    /** The mainnet explorer through the Blockscout PRO API; needs `blockscout.key` in the Gradle properties. */
    @Test
    fun mainnetExplorerThroughBlockscoutPro() = runTest {
        assumeTrue(BlockscoutPro.isConfigured)
        val mainnet = ArcNetwork.MAINNET
        val api = ArcscanApi(OkHttpClient(), BlockscoutPro.baseUrl(mainnet.chainId), BlockscoutPro.apiKey)
        assertTrue(api.transactions(mainnet.eurc).isNotEmpty())
        assertTrue(api.tokenTransfers(mainnet.eurc).isNotEmpty())
        assertTrue(api.tokenHolders(mainnet.eurc).isNotEmpty())
        assertTrue(api.isVerified(mainnet.eurc))
        api.tokenBalances(mainnet.eurc)
        val mainnetRpc = ArcRpc(mainnet, JsonRpcClient(OkHttpClient(), mainnet.rpcUrl))
        val report = TokenInspector(mainnet, mainnetRpc, api).inspect(mainnet.eurc)
        assertEquals(TokenReport.Verdict.Official, report.verdict)
    }

    /** Token check on real contracts: Circle's EURC, a fake "USD Coin", and an upgradeable test token. */
    @Test
    fun liveTokenCheck() = runTest {
        val inspector = TokenInspector(ArcNetwork.TESTNET, rpc, ArcscanApi(OkHttpClient(), ArcNetwork.TESTNET.explorerUrl))
        val eurc = inspector.inspect(ArcNetwork.TESTNET.eurc)
        val fake = inspector.inspect(EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2"))
        val moon = inspector.inspect(EvmAddress("0x6b64b4BE058d33Fc37f45a92Ff7A45DA41DbF12b"))
        listOf(eurc, fake, moon).forEach { println("Live token check: ${it.symbol} ${it.verdict} ${it.findings}") }
        assertEquals(TokenReport.Verdict.Official, eurc.verdict)
        assertTrue(TokenFinding.Upgradeable in eurc.findings && TokenFinding.CanBlockAddresses in eurc.findings)
        assertEquals(TokenReport.Verdict.Danger, fake.verdict)
        assertEquals(TokenFinding.ImitatesCircle, fake.findings.first())
        assertTrue(TokenFinding.Upgradeable in moon.findings && TokenFinding.CanMint in moon.findings)
    }

    /** A real wallet on testnet with a known unlimited USDC approval to XyloRouter. */
    @Test
    fun liveAllowanceScan() = runTest {
        val http = OkHttpClient()
        val scanner = AllowanceScanner(ArcscanApi(http, ArcNetwork.TESTNET.explorerUrl), rpc, TokenReader(rpc))
        val found = scanner.scan(EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33"))
        found.forEach { println("Live allowance: ${it.tokenInfo.symbol} → ${it.spenderName ?: it.spender} unlimited=${it.unlimited}") }
        assertTrue(found.any { it.spender == EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023") && it.tokenInfo.symbol == "USDC" })
    }

    /** Dry run of revoking that approval as its owner: decoded as a revoke, and the chain says it would succeed. */
    @Test
    fun liveRevokeSimulation() = runTest {
        val owner = EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33")
        val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
        val result = TransactionSimulator(rpc).simulate(owner, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), Erc20.approve(spender, BigInteger.ZERO))
        assertEquals(listOf(TxEffect.RevokesAllowance(Usdc.ERC20_ADDRESS, spender)), result.effects)
        assertEquals(DryRun.Succeeds, result.dryRun)
    }

    /**
     * A test wallet that gave XyloRouter unlimited USDC and then removed it in the app
     * (approve, then revoke in the app): the allowance is zero and the scan no longer lists it.
     */
    @Test
    fun liveRevokedAllowanceIsGone() = runTest {
        val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
        val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
        val allowance = Abi.uint(rpc.call(Usdc.ERC20_ADDRESS, Erc20.allowance(owner, spender)).copyOf(Abi.WORD))
        assertEquals(BigInteger.ZERO, allowance)

        val scanner = AllowanceScanner(ArcscanApi(OkHttpClient(), ArcNetwork.TESTNET.explorerUrl), rpc, TokenReader(rpc))
        assertTrue(scanner.scan(owner).none { it.spender == spender })
    }

    /** The token contracts in [ArcNetwork] are the real EURC and USYC: symbol and decimals match [Asset]. */
    @Test
    fun liveAssetContracts() = runTest {
        val reader = TokenReader(rpc)
        for (asset in listOf(Asset.EURC, Asset.USYC)) {
            val info = reader.info(ArcNetwork.TESTNET.tokenOf(asset))
            assertEquals(asset.symbol, info.symbol)
            assertEquals(asset.decimals, info.decimals)
        }
        val balances = AssetBalances(rpc).of(EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc"))
        println("Live balances of the test wallet: " + balances.map { (a, v) -> AssetFormat.balance(a, v) })
    }

    /** Sending more USDC than the wallet has: the dry run must say it fails. */
    @Test
    fun liveDryRunCatchesAnOverspend() = runTest {
        val poor = EvmAddress("0x000000000000000000000000000000000000dEaD")
        val tooMuch = Erc20.transfer(EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33"), BigInteger.TEN.pow(30))
        val result = TransactionSimulator(rpc).simulate(poor, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), tooMuch)
        println("Live overspend dry run: ${result.dryRun}")
        assertTrue(result.dryRun is DryRun.Fails)
    }

    @Test
    fun liveFeeSuggestionAndNonce() = runTest {
        val fees = rpc.feeSuggestion()
        assertTrue(fees.baseFeePerGas > BigInteger.ZERO)
        assertTrue(fees.maxFeePerGas > fees.expectedFeePerGas)
        assertEquals(BigInteger.ZERO, rpc.nonce(EvmAddress("0x000000000000000000000000000000000000dEaD")))
    }

    @Test
    fun plainTransferCostsUnderOneCent() = runTest {
        val from = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        val to = EvmAddress("0x000000000000000000000000000000000000dEaD")
        val gas = rpc.estimateGas(from, to, TokenAmount.zero(Usdc.NATIVE_DECIMALS))
        val fee = Fees.of(gas, rpc.gasPrice())
        println("Live fee for a plain transfer: $gas gas → ${DollarFormat.fee(fee)} (${fee.toBigDecimal().toPlainString()} USDC)")
        assertTrue(fee < TokenAmount.parse("0.01", Usdc.NATIVE_DECIMALS)!!)
    }

    /** The key of a real wallet comes out of its real transactions, and a never-used address has none. */
    @Test
    fun liveNoteKeyIsRecoveredFromARealTransaction() = runTest {
        val finder = NoteRecipients(rpc, ArcscanApi(OkHttpClient(), ArcNetwork.TESTNET.explorerUrl), ArcNetwork.TESTNET)
        val testWallet = EvmAddress("0x862655293f07C9C4cf3B7eCbd33D4553D1E733C9")
        val found = finder.keyOf(testWallet)
        println("Live note key: $found")
        assertTrue(found is NoteKey.Ready && found.key.size == 33)
        assertEquals(NoteKey.NotYet, finder.keyOf(EvmAddress.fromAnyCase("0x" + "5a".repeat(20))))
    }
}
