package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.TokenInspector
import app.gallium.wallet.core.chain.TokenReader
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionSimulator
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** The "Check this address" flow of [SendViewModel]: the server's advice on the recipient. */
@OptIn(ExperimentalCoroutinesApi::class)
class SendViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")

    // No explorer: history is simply empty, and notes are "unavailable". Neither matters for these tests.
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = false)
    private val api = ControlledRiskApi()
    private val tempFiles = mutableListOf<File>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    private fun viewModel(
        riskApi: ControlledRiskApi = api,
        contacts: List<Contact> = emptyList(),
    ): SendViewModel {
        val rpc = OfflineRpc(network)
        val vault = FakeVault(owner)
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction = error("unused")
        }
        val simulator = TransactionSimulator(rpc)
        val vm = SendViewModel(
            savedState = SavedStateHandle(),
            seedVault = vault,
            rpc = rpc,
            balances = AssetBalances(rpc),
            planner = TransactionPlanner(rpc),
            previewer = TransactionPreviewer(network, simulator, TokenReader(rpc), UnavailableExplorerApi, TokenInspector(network, rpc, UnavailableExplorerApi)),
            sender = TransactionSender(signer, rpc) { },
            contactBook = FakeContacts(contacts),
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, dispatcher),
            scheduledTransfers = FakeScheduled(),
            noteRecipients = NoteRecipients(rpc, UnavailableExplorerApi, network),
            paymentNotes = FakeNotes(),
            addressRiskApi = riskApi,
            profile = ActiveProfile(),
            settings = FakeSettings(),
        )
        // Lets the init coroutines (history refresh, contact watch) settle before the test starts.
        dispatcher.scheduler.runCurrent()
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    private fun SendViewModel.type(address: EvmAddress) = onRecipientChanged(address.checksummed)

    private fun risk(level: RiskLevel) = AddressRisk(level, "Summary for $level")

    @Test
    fun startsIdle() = test {
        val vm = viewModel()
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun availabilityFollowsTheApi() = test {
        assertTrue(viewModel(ControlledRiskApi(isAvailable = true)).serverCheckAvailable)
        assertFalse(viewModel(ControlledRiskApi(isAvailable = false)).serverCheckAvailable)
    }

    @Test
    fun everyColourEndsInDoneForTheCheckedAddress() = test {
        RiskLevel.entries.forEach { level ->
            val fresh = ControlledRiskApi()
            val vm = viewModel(fresh)
            vm.type(alice)
            vm.onCheckAddress()
            assertEquals(ServerCheck.Checking, vm.serverCheck.value)
            runCurrent()
            assertEquals(1, fresh.calls.size)
            assertEquals(alice, fresh.calls[0].address)
            assertEquals(network.chainId, fresh.calls[0].chainId)

            fresh.calls[0].answer.complete(risk(level))
            runCurrent()
            assertEquals(ServerCheck.Done(alice, risk(level)), vm.serverCheck.value)
        }
    }

    @Test
    fun aServerFailureShowsFailedAndSendingStillWorks() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()
        api.calls[0].answer.completeExceptionally(ChainException("down"))
        runCurrent()

        assertEquals(ServerCheck.Failed, vm.serverCheck.value)
        assertTrue((vm.step.value as SendStep.Recipient).canContinue)
    }

    @Test
    fun aCheckIsIgnoredWhenThereIsNoValidRecipient() = test {
        val vm = viewModel()
        val inputs = listOf(
            "",
            "0x1234",
            // Right letters, wrong capitals: a typo the checksum catches.
            alice.checksummed.dropLast(2) + alice.checksummed.takeLast(2).lowercase(),
            owner.checksummed,
        )
        inputs.forEach { text ->
            vm.onRecipientChanged(text)
            vm.onCheckAddress()
            runCurrent()
            assertEquals("for \"$text\"", ServerCheck.Idle, vm.serverCheck.value)
        }
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun typingSomethingElseClearsTheResult() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()
        api.calls[0].answer.complete(risk(RiskLevel.Green))
        runCurrent()
        assertTrue(vm.serverCheck.value is ServerCheck.Done)

        vm.type(bob)
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun typingWhileCheckingCancelsTheCheckAndALateAnswerIsDropped() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()

        vm.type(bob)
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
        api.calls[0].answer.complete(risk(RiskLevel.Red))
        runCurrent()
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun scanningACodeClearsTheResultAndCancelsTheCheck() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()

        vm.onScanned(bob.checksummed)
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
        api.calls[0].answer.complete(risk(RiskLevel.Yellow))
        runCurrent()
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun aCodeThatIsNotAnAddressAlsoClearsTheResult() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()
        api.calls[0].answer.complete(risk(RiskLevel.Green))
        runCurrent()

        vm.onScanned("hello")
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun pickingAContactClearsTheResultAndCancelsTheCheck() = test {
        val vm = viewModel(contacts = listOf(Contact("Bob", bob)))
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()

        vm.onContactPicked(Contact("Bob", bob))
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
        api.calls[0].answer.complete(risk(RiskLevel.Red))
        runCurrent()
        assertEquals(ServerCheck.Idle, vm.serverCheck.value)
    }

    @Test
    fun aResultBelongsToItsAddress() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()
        api.calls[0].answer.complete(risk(RiskLevel.Green))
        runCurrent()
        assertEquals(ServerCheck.Done(alice, risk(RiskLevel.Green)), vm.serverCheck.value)

        vm.type(bob)
        vm.onCheckAddress()
        runCurrent()
        assertEquals(bob, api.calls[1].address)
        api.calls[1].answer.complete(risk(RiskLevel.Red))
        runCurrent()
        assertEquals(ServerCheck.Done(bob, risk(RiskLevel.Red)), vm.serverCheck.value)
    }

    @Test
    fun checkingTwiceCancelsTheFirstCheck() = test {
        val vm = viewModel()
        vm.type(alice)
        vm.onCheckAddress()
        runCurrent()
        vm.onCheckAddress()
        runCurrent()
        assertEquals(2, api.calls.size)

        // The first, slower answer must not win over the second.
        api.calls[1].answer.complete(risk(RiskLevel.Green))
        runCurrent()
        assertEquals(ServerCheck.Done(alice, risk(RiskLevel.Green)), vm.serverCheck.value)
        api.calls[0].answer.complete(risk(RiskLevel.Red))
        runCurrent()
        assertEquals(ServerCheck.Done(alice, risk(RiskLevel.Green)), vm.serverCheck.value)
    }
}
