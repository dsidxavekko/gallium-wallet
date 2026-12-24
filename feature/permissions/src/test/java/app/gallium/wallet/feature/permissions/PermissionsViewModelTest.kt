package app.gallium.wallet.feature.permissions

import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.AddressRiskApi
import app.gallium.wallet.core.chain.AddressRole
import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ApprovalEvent
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTokenBalance
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TokenHolder
import app.gallium.wallet.core.chain.TokenInspector
import app.gallium.wallet.core.chain.TokenReader
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionSimulator
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "Check this app" on [PermissionsViewModel]: the server's opinion of a permission's spender, on demand only. */
@OptIn(ExperimentalCoroutinesApi::class)
class PermissionsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val router = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val bridge = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")

    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = true)
    private val tempFiles = mutableListOf<File>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    private fun viewModel(
        riskApi: AddressRiskApi,
        rpc: AllowanceRpc = AllowanceRpc(network),
        explorer: ApprovalsExplorer = ApprovalsExplorer(listOf(router, bridge)),
    ): PermissionsViewModel {
        val vault = FakeVault(owner)
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction) =
                SignedTransaction(byteArrayOf(1, 2, 3), "0x" + "ab".repeat(32))
        }
        val vm = PermissionsViewModel(
            seedVault = vault,
            rpc = rpc,
            scanner = AllowanceScanner(explorer, rpc, TokenReader(rpc)),
            planner = TransactionPlanner(rpc),
            previewer = TransactionPreviewer(network, TransactionSimulator(rpc), TokenReader(rpc), explorer, TokenInspector(network, rpc, explorer)),
            sender = TransactionSender(signer, rpc) { },
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, dispatcher),
            riskApi = riskApi,
        )
        // The first scan of the list.
        dispatcher.scheduler.advanceUntilIdle()
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    private fun risk(level: RiskLevel) = AddressRisk(level, "Summary for $level")

    @Test
    fun theListLoadsAndNothingIsCheckedByItself() = test {
        val api = ControlledRiskApi()
        val vm = viewModel(api)
        val loaded = vm.state.value as PermissionsState.Loaded
        assertEquals(setOf(router, bridge), loaded.items.map { it.spender }.toSet())
        assertTrue(vm.appCheckAvailable)
        assertTrue(api.calls.isEmpty())
        assertTrue(vm.appChecks.value.isEmpty())
    }

    @Test
    fun withoutAServerNoCheckIsOfferedOrSent() = test {
        val api = ControlledRiskApi(isAvailable = false)
        val vm = viewModel(api)
        assertFalse(vm.appCheckAvailable)
        vm.onCheckApp(router)
        runCurrent()
        assertTrue(api.calls.isEmpty())
        assertTrue(vm.appChecks.value.isEmpty())
    }

    @Test
    fun theCheckAsksAboutTheSpenderOnThisNetwork() = test {
        val api = ControlledRiskApi()
        val vm = viewModel(api)
        vm.onCheckApp(router)
        assertEquals(AppCheck.Checking, vm.appChecks.value[router])
        runCurrent()
        assertEquals(1, api.calls.size)
        assertEquals(router, api.calls[0].address)
        assertEquals(network.chainId, api.calls[0].chainId)
        assertEquals(AddressRole.Spender, api.calls[0].role)
    }

    @Test
    fun everyColourEndsInDoneForThatSpenderOnly() = test {
        RiskLevel.entries.forEach { level ->
            val api = ControlledRiskApi()
            val vm = viewModel(api)
            vm.onCheckApp(router)
            runCurrent()
            api.calls[0].answer.complete(risk(level))
            runCurrent()
            assertEquals(AppCheck.Done(risk(level)), vm.appChecks.value[router])
            assertEquals(null, vm.appChecks.value[bridge])
        }
    }

    @Test
    fun aSecondTapWhileCheckingSendsNothingMore() = test {
        val api = ControlledRiskApi()
        val vm = viewModel(api)
        vm.onCheckApp(router)
        runCurrent()
        vm.onCheckApp(router)
        runCurrent()
        assertEquals(1, api.calls.size)
    }

    @Test
    fun aFailureShowsFailedAndRetryAsksAgain() = test {
        val api = ControlledRiskApi()
        val vm = viewModel(api)
        vm.onCheckApp(bridge)
        runCurrent()
        api.calls[0].answer.completeExceptionally(ChainException("offline"))
        runCurrent()
        assertEquals(AppCheck.Failed, vm.appChecks.value[bridge])

        vm.onCheckApp(bridge)
        assertEquals(AppCheck.Checking, vm.appChecks.value[bridge])
        runCurrent()
        assertEquals(2, api.calls.size)
        api.calls[1].answer.complete(risk(RiskLevel.Yellow))
        runCurrent()
        assertEquals(AppCheck.Done(risk(RiskLevel.Yellow)), vm.appChecks.value[bridge])
    }

    @Test
    fun resultsStayWhenTheListIsRefreshed() = test {
        val api = ControlledRiskApi()
        val vm = viewModel(api)
        vm.onCheckApp(router)
        runCurrent()
        api.calls[0].answer.complete(risk(RiskLevel.Red))
        runCurrent()

        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.state.value is PermissionsState.Loaded)
        assertEquals(AppCheck.Done(risk(RiskLevel.Red)), vm.appChecks.value[router])
        assertEquals(1, api.calls.size)
    }

    @Test
    fun aRefreshStillRunningDoesNotTakeTheConfirmationAway() = test {
        val vm = viewModel(ControlledRiskApi())
        val item = (vm.state.value as PermissionsState.Loaded).items.first()
        vm.refresh()
        vm.onRemove(item)
        advanceUntilIdle()
        assertEquals(item, (vm.state.value as PermissionsState.Confirm).item)
    }

    @Test
    fun aListThatCouldNotBeCheckedAgainIsMarkedIncomplete() = test {
        val explorer = ApprovalsExplorer(listOf(router))
        val vm = viewModel(ControlledRiskApi(), explorer = explorer)
        assertFalse((vm.state.value as PermissionsState.Loaded).incomplete)
        explorer.offline = true
        vm.refresh()
        advanceUntilIdle()
        assertTrue((vm.state.value as PermissionsState.Loaded).incomplete)
    }

    @Test
    fun aRemovedPermissionStaysHiddenWhileTheNodeLagsAndComesBackWhenGivenAgain() = test {
        val rpc = AllowanceRpc(network).apply { acceptsSends = true }
        val vm = viewModel(ControlledRiskApi(), rpc = rpc)
        val item = (vm.state.value as PermissionsState.Loaded).items.first { it.spender == router }
        fun spenders() = (vm.state.value as PermissionsState.Loaded).items.map { it.spender }.toSet()

        vm.onRemove(item)
        advanceUntilIdle()
        vm.approval.startPin()
        "135790".forEach { vm.approval.onDigit(it) }
        // The PIN is checked on a real background thread.
        val deadline = System.currentTimeMillis() + 5_000
        while ((vm.state.value as? PermissionsState.Loaded)?.notice != Notice.Removed) {
            assertTrue("the removal never finished", System.currentTimeMillis() < deadline)
            Thread.sleep(10)
            advanceUntilIdle()
        }
        assertEquals(setOf(bridge), spenders())

        // The node still answers with the old amount.
        vm.refresh()
        advanceUntilIdle()
        assertEquals(setOf(bridge), spenders())

        rpc.removed += router
        vm.refresh()
        advanceUntilIdle()
        rpc.removed -= router
        vm.refresh()
        advanceUntilIdle()
        assertEquals(setOf(router, bridge), spenders())
    }
}

/** The server, under the test's control: each call is recorded and waits for the test to answer it. */
private class ControlledRiskApi(override val isAvailable: Boolean = true) : AddressRiskApi {
    class Call(val address: EvmAddress, val chainId: Long, val role: AddressRole) {
        val answer = CompletableDeferred<AddressRisk>()
    }

    val calls = mutableListOf<Call>()

    override suspend fun check(address: EvmAddress, chainId: Long, role: AddressRole): AddressRisk {
        val call = Call(address, chainId, role).also(calls::add)
        return call.answer.await()
    }
}

/** Every contract call answers 1: each permission still allows one unit. Nothing may be sent. */
private class AllowanceRpc(override val network: ArcNetwork) : ChainRpc {
    private val one = ByteArray(32).also { it[31] = 1 }
    var acceptsSends = false
    val removed = mutableSetOf<EvmAddress>()

    override suspend fun nativeBalance(address: EvmAddress): TokenAmount = TokenAmount(BigInteger.TEN.pow(20), 18)
    override suspend fun gasPrice(): BigInteger = BigInteger.TEN.pow(9)
    override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = BigInteger.valueOf(40_000)
    override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray {
        val asked = Hex.encode(data).lowercase()
        return if (removed.any { asked.endsWith(it.checksummed.drop(2).lowercase()) }) ByteArray(32) else one.copyOf()
    }
    override suspend fun code(address: EvmAddress): ByteArray = ByteArray(0)
    override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = ByteArray(32)
    override suspend fun feeSuggestion(): FeeSuggestion = FeeSuggestion(BigInteger.TEN.pow(9), BigInteger.TEN.pow(8))
    override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.ZERO
    override suspend fun sendRawTransaction(raw: ByteArray): String = if (acceptsSends) "0x" + "ab".repeat(32) else error("a test must not broadcast")
    override suspend fun receiptStatus(hash: String): ReceiptStatus? =
        if (acceptsSends) ReceiptStatus.Success else error("a test must not broadcast")
}

/** One USDC approval per spender; nothing else is indexed. */
private class ApprovalsExplorer(private val spenders: List<EvmAddress>) : ExplorerApi {
    var offline = false

    override suspend fun approvalEvents(owner: EvmAddress): List<ApprovalEvent> = if (offline) throw ChainException("offline") else
        spenders.mapIndexed { i, spender -> ApprovalEvent(Usdc.ERC20_ADDRESS, spender, blockNumber = 100L + i, timestamp = 1_793_448_000L + i) }

    override suspend fun contractName(address: EvmAddress): String? = null
    override suspend fun transactions(address: EvmAddress): List<ExplorerTx> = emptyList()
    override suspend fun tokenTransfers(address: EvmAddress): List<ExplorerTokenTransfer> = emptyList()
    override suspend fun tokenHolders(token: EvmAddress): List<TokenHolder> = emptyList()
    override suspend fun tokenBalances(owner: EvmAddress): List<ExplorerTokenBalance> = emptyList()
    override suspend fun isVerified(contract: EvmAddress): Boolean = false
}

private class FakeVault(private val address: EvmAddress?) : SeedVault {
    override fun hasWallet() = address != null
    override fun address() = address
    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
    override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> =
        PinCheck.Ok(checkNotNull(SeedPhrase.parse("test test test test test test test test test test test junk")))
    override fun pinLockoutRemaining(): Long = error("unused")
    override fun isBiometricsEnabled(): Boolean = false
    override fun biometricCipherForEnroll(): Cipher = error("unused")
    override fun disableBiometrics() = Unit
    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
    override fun biometricCipherForUnlock(): Cipher? = error("unused")
    override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
}
