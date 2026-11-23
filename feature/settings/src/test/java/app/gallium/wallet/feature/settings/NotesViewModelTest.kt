package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.SignedTransactionFields
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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

/**
 * The "Receive notes" screen: whether the wallet's key can already be read from the chain, and the one empty payment
 * to itself that makes it readable. The signed transaction is ethers.js output for the key 0x11…11 (address 0x19E7…Ff2A).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val hash = "0x" + "aa".repeat(32)
    private val tempFiles = mutableListOf<File>()
    private val settings = CardSettings()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    /** Only the Home card's flag matters here; everything else is inert. */
    private class CardSettings : AppSettings {
        var done = false
        override val notesCardDone: Flow<Boolean> get() = flowOf(done)
        override suspend fun markNotesCardDone() { done = true }
        override val themeMode: Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM)
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override val accentColor: Flow<AccentColor> = flowOf(AccentColor.WALLPAPER)
        override suspend fun setAccentColor(accent: AccentColor) = Unit
        override val totalCurrency: Flow<Fiat> = flowOf(Fiat.USD)
        override suspend fun setTotalCurrency(currency: Fiat) = Unit
        override val tutorialDone: Flow<Boolean> = flowOf(true)
        override suspend fun setTutorialDone(done: Boolean) = Unit
        override val incomingAlerts: Flow<Boolean> = flowOf(false)
        override suspend fun setIncomingAlerts(enabled: Boolean) = Unit
        override val suspiciousAlerts: Flow<Boolean> = flowOf(false)
        override suspend fun setSuspiciousAlerts(enabled: Boolean) = Unit
        override val usedActions: Flow<Set<String>> = flowOf(emptySet())
        override suspend fun markActionUsed(action: String) = Unit
        override val simpleMode: Flow<Boolean> = flowOf(false)
        override suspend fun setSimpleMode(enabled: Boolean) = Unit
        override val backupCheck: Flow<BackupCheckState> = flowOf(BackupCheckState())
        override suspend fun startBackupClock(now: Long) = Unit
        override suspend fun markBackupChecked(now: Long) = Unit
        override suspend fun snoozeBackupReminder(until: Long) = Unit
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val signed = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = hex("1563915e194d8cfba1943570603f7606a3115508"), value = BigInteger("500000000000000000"),
        data = hex("474e01deadbeef"), hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    private class ScriptedRpc(
        override val network: ArcNetwork,
        val onChain: SignedTransactionFields?,
        var balance: BigInteger = BigInteger.TEN.pow(20),
        var pricingFails: Boolean = false,
    ) : ChainRpc {
        override suspend fun nativeBalance(address: EvmAddress) = TokenAmount(balance, 18)
        override suspend fun gasPrice(): BigInteger = BigInteger.TEN.pow(9)
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger {
            if (pricingFails) throw ChainException("offline")
            return BigInteger.valueOf(21_000)
        }
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun feeSuggestion() = FeeSuggestion(BigInteger.TEN.pow(9), BigInteger.TEN.pow(8))
        override suspend fun nonce(address: EvmAddress): BigInteger = BigInteger.ZERO
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("a test must not broadcast")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("a test must not broadcast")
        override suspend fun signedTransaction(hash: String): SignedTransactionFields? = onChain
    }

    /** The wallet's own sent transactions, as the explorer lists them; [down] makes the explorer fail. */
    private inner class Explorer(val sent: List<ExplorerTx>, val down: Boolean = false) : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress) = error("unused")
        override suspend fun transactions(address: EvmAddress) = error("unused")
        override suspend fun sentTransactions(address: EvmAddress) = if (down) throw ChainException("down") else sent
        override suspend fun tokenTransfers(address: EvmAddress) = error("unused")
        override suspend fun tokenHolders(token: EvmAddress) = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress) = error("unused")
        override suspend fun isVerified(contract: EvmAddress) = error("unused")
    }

    private fun sentTx() = ExplorerTx(hash, owner, owner, TokenAmount.zero(18), ByteArray(0), TokenAmount.zero(18), false, 1_700_000_000, null)

    private fun viewModel(
        rpc: ScriptedRpc = ScriptedRpc(ArcNetwork.TESTNET, onChain = signed),
        explorer: ExplorerApi = Explorer(listOf(sentTx())),
    ): NotesViewModel {
        val vault = object : SeedVault by FakeVault() {
            override fun address() = owner
        }
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction = error("unused")
        }
        val vm = NotesViewModel(
            seedVault = vault,
            rpc = rpc,
            recipients = NoteRecipients(rpc, explorer, rpc.network),
            planner = TransactionPlanner(rpc),
            sender = TransactionSender(signer, rpc) { },
            history = ActivityRepository(vault, UnavailableExplorerApi, rpc.network, cache, identity, { 0L }, dispatcher),
            settings = settings,
            network = rpc.network,
        )
        dispatcher.scheduler.runCurrent()
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    @Test
    fun aKeyThatIsAlreadyReadableMeansNotesAreOn() = test {
        assertEquals(NotesState.On, viewModel().state.value)
    }

    @Test
    fun aReadableKeyAlsoClearsTheHomeOffer() = test {
        viewModel()
        assertTrue(settings.done)
    }

    @Test
    fun aWalletThatNeverSignedAnythingKeepsTheHomeOffer() = test {
        viewModel(explorer = Explorer(emptyList()))
        assertFalse(settings.done)
    }

    @Test
    fun aWalletThatNeverSignedAnythingIsOffAndCanTurnNotesOn() = test {
        val vm = viewModel(explorer = Explorer(emptyList()))
        assertEquals(NotesState.Off(), vm.state.value)
    }

    @Test
    fun anExplorerThatFailsIsReportedAsNotChecked() = test {
        val vm = viewModel(explorer = Explorer(emptyList(), down = true))
        assertEquals(NotesState.Off(couldNotCheck = true), vm.state.value)
    }

    @Test
    fun checkingAgainPicksUpAKeyThatAppearedMeanwhile() = test {
        var down = true
        val rpc = ScriptedRpc(ArcNetwork.TESTNET, onChain = signed)
        val flaky = object : ExplorerApi by Explorer(listOf(sentTx())) {
            override suspend fun sentTransactions(address: EvmAddress) = if (down) throw ChainException("down") else listOf(sentTx())
        }
        val vm = viewModel(rpc = rpc, explorer = flaky)
        assertEquals(NotesState.Off(couldNotCheck = true), vm.state.value)
        down = false
        vm.check()
        dispatcher.scheduler.runCurrent()
        assertEquals(NotesState.On, vm.state.value)
    }

    @Test
    fun aNetworkWithoutAnExplorerSaysUnavailableWithoutAsking() = test {
        val rpc = ScriptedRpc(ArcNetwork.MAINNET.copy(explorerApiAvailable = false), onChain = signed)
        assertEquals(NotesState.Unavailable, viewModel(rpc = rpc).state.value)
    }

    @Test
    fun turningOnPricesAnEmptyPaymentToTheWalletItself() = test {
        val vm = viewModel(explorer = Explorer(emptyList()))
        vm.onTurnOn()
        assertTrue(vm.state.value is NotesState.Confirm)
        dispatcher.scheduler.runCurrent()
        val confirm = vm.state.value as NotesState.Confirm
        val quote = checkNotNull(confirm.quote)
        assertEquals(owner, quote.from)
        assertEquals(owner, quote.to)
        assertEquals(BigInteger.ZERO, quote.value.units)
        assertEquals(0, quote.data.size)
        assertEquals(null, confirm.problem)
    }

    @Test
    fun aWalletThatCannotPayTheFeeIsToldSoAndNothingIsPriced() = test {
        val rpc = ScriptedRpc(ArcNetwork.TESTNET, onChain = null, balance = BigInteger.ZERO)
        val vm = viewModel(rpc = rpc, explorer = Explorer(emptyList()))
        vm.onTurnOn()
        dispatcher.scheduler.runCurrent()
        assertEquals(NotesProblem.NotEnoughForFee, (vm.state.value as NotesState.Confirm).problem)
    }

    @Test
    fun anUnreachableNetworkIsAProblemNotACrash() = test {
        val rpc = ScriptedRpc(ArcNetwork.TESTNET, onChain = null, pricingFails = true)
        val vm = viewModel(rpc = rpc, explorer = Explorer(emptyList()))
        vm.onTurnOn()
        dispatcher.scheduler.runCurrent()
        assertEquals(NotesProblem.Network, (vm.state.value as NotesState.Confirm).problem)
    }

    @Test
    fun backFromTheConfirmationReturnsToOffAndThenLeavesTheScreen() = test {
        val vm = viewModel(explorer = Explorer(emptyList()))
        vm.onTurnOn()
        dispatcher.scheduler.runCurrent()
        assertTrue(vm.onBack())
        assertEquals(NotesState.Off(), vm.state.value)
        assertFalse(vm.onBack())
    }
}
