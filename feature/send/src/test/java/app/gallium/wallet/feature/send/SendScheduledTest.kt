package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.NoteRecipients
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
import app.gallium.wallet.core.data.WalletProfile
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.ScheduledTransfer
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

/**
 * "Send later" in [SendViewModel]: saving a reminder from the review, and opening Send from a reminder. The money
 * never moves in these tests (the node refuses to broadcast); what is checked is what is promised and what is kept.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendScheduledTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = false)
    private val tempFiles = mutableListOf<File>()
    private val five = Asset.USDC.parse("5")!!

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    private fun planned(id: String = "plan-1", to: EvmAddress = alice, chainId: Long = network.chainId, at: Long = 5_000L) =
        ScheduledTransfer(id, chainId, Asset.USDC, to, five, at)

    private fun viewModel(
        schedule: FakeScheduled,
        opened: String? = null,
        profile: ActiveProfile = ActiveProfile(),
        savedState: SavedStateHandle = SavedStateHandle(if (opened == null) emptyMap() else mapOf(SendViewModel.SCHEDULED_ARG to opened)),
    ): SendViewModel {
        val rpc = FundedRpc(network)
        val vault = FakeVault(owner)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction = error("unused")
        }
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val vm = SendViewModel(
            savedState = savedState,
            seedVault = vault,
            rpc = rpc,
            balances = AssetBalances(rpc),
            planner = TransactionPlanner(rpc),
            previewer = TransactionPreviewer(network, TransactionSimulator(rpc), TokenReader(rpc), UnavailableExplorerApi, TokenInspector(network, rpc, UnavailableExplorerApi)),
            sender = TransactionSender(signer, rpc) { },
            contactBook = FakeContacts(),
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, dispatcher),
            scheduledTransfers = schedule,
            noteRecipients = NoteRecipients(rpc, UnavailableExplorerApi, network),
            paymentNotes = FakeNotes(),
            addressRiskApi = ControlledRiskApi(isAvailable = false),
            profile = profile,
            settings = FakeSettings(),
        )
        dispatcher.scheduler.runCurrent()
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    /** Recipient → amount → review, as a person would. */
    private fun TestScope.toReview(vm: SendViewModel, to: EvmAddress = alice, text: String = "5"): SendStep.Review {
        vm.onRecipientChanged(to.checksummed)
        vm.onRecipientContinue()
        runCurrent()
        vm.onAmountChanged(text)
        vm.onAmountContinue()
        runCurrent()
        return vm.step.value as SendStep.Review
    }

    @Test
    fun sendLaterSavesTheTransferAndShowsTheReminder() = test {
        val schedule = FakeScheduled()
        val vm = viewModel(schedule)
        toReview(vm)

        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()

        val saved = schedule.transfers.value.single()
        assertEquals(network.chainId, saved.chainId)
        assertEquals(Asset.USDC, saved.asset)
        assertEquals(alice, saved.to)
        assertEquals(five, saved.amount)
        assertEquals(9_000L, saved.at)
        assertEquals(SendStep.Scheduled(five, Asset.USDC, alice, null, 9_000L, true), vm.step.value)
    }

    @Test
    fun schedulingAPaymentToSomeoneElseKeepsTheOpenedReminder() = test {
        val schedule = FakeScheduled(listOf(planned()))
        val vm = viewModel(schedule, opened = "plan-1")
        toReview(vm, to = bob)

        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()

        assertEquals(listOf(alice, bob), schedule.transfers.value.map { it.to })
    }

    @Test
    fun schedulingAnotherAmountKeepsTheOpenedReminder() = test {
        val schedule = FakeScheduled(listOf(planned()))
        val vm = viewModel(schedule, opened = "plan-1")
        toReview(vm, text = "4")

        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()

        assertEquals(2, schedule.transfers.value.size)
    }

    @Test
    fun scanningAPlainAddressKeepsTheChosenToken() = test {
        val vm = viewModel(FakeScheduled())
        val eurc = network.tokenOf(Asset.EURC).checksummed
        vm.onScanned("ethereum:$eurc@${network.chainId}/transfer?address=${alice.checksummed}&uint256=1000000")
        vm.onScanned(bob.checksummed)
        vm.onRecipientContinue()
        runCurrent()

        assertEquals(Asset.EURC, (vm.step.value as SendStep.Amount).asset)
    }

    @Test
    fun theScannedWarningSurvivesTheAppBeingClosed() = test {
        val saved = SavedStateHandle(
            mapOf("draft_to" to alice.checksummed, "draft_asset" to Asset.USDC.name, "draft_text" to "5", "draft_scan" to "1"),
        )
        val vm = viewModel(FakeScheduled(), savedState = saved)
        vm.onRecipientContinue()
        runCurrent()

        assertEquals(ScanNote.OtherNetwork(1), (vm.step.value as SendStep.Amount).scanNote)
    }

    @Test
    fun theDecoyWalletCannotScheduleAnything() = test {
        val schedule = FakeScheduled()
        val profile = ActiveProfile().apply { set(WalletProfile.DECOY) }
        val vm = viewModel(schedule, profile = profile)
        toReview(vm)

        assertFalse(vm.scheduleAvailable)
        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()

        assertTrue(schedule.transfers.value.isEmpty())
        assertTrue(vm.step.value is SendStep.Review)
    }

    @Test
    fun theRealWalletCanSchedule() = test {
        assertTrue(viewModel(FakeScheduled()).scheduleAvailable)
    }

    @Test
    fun theReminderStateTellsWhetherRemindersAreOn() = test {
        val vm = viewModel(FakeScheduled())
        toReview(vm)
        vm.onSchedule(at = 9_000L, remindersOn = false)
        runCurrent()
        assertEquals(false, (vm.step.value as SendStep.Scheduled).remindersOn)
    }

    @Test
    fun aFailedSaveKeepsTheReviewAndPromisesNothing() = test {
        val schedule = FakeScheduled(failWrites = true)
        val vm = viewModel(schedule)
        val review = toReview(vm)

        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()

        assertTrue(schedule.transfers.value.isEmpty())
        assertEquals(review.recipient, (vm.step.value as SendStep.Review).recipient)
    }

    @Test
    fun sendLaterOutsideTheReviewDoesNothing() = test {
        val schedule = FakeScheduled()
        val vm = viewModel(schedule)
        // Still on the recipient step.
        vm.onSchedule(at = 9_000L, remindersOn = true)
        runCurrent()
        assertTrue(schedule.transfers.value.isEmpty())
        assertTrue(vm.step.value is SendStep.Recipient)
    }

    @Test
    fun openingAReminderFillsInTheRecipientAndTheAmount() = test {
        val vm = viewModel(FakeScheduled(listOf(planned())), opened = "plan-1")
        runCurrent()

        val recipient = vm.step.value as SendStep.Recipient
        assertEquals(alice.checksummed, recipient.text)
        vm.onRecipientContinue()
        runCurrent()
        val amount = vm.step.value as SendStep.Amount
        assertEquals(Asset.USDC, amount.asset)
        assertEquals("5", amount.text)
    }

    @Test
    fun aReminderIsStillAnOrdinarySendWithAFreshReview() = test {
        val schedule = FakeScheduled(listOf(planned()))
        val vm = viewModel(schedule, opened = "plan-1")
        runCurrent()
        vm.onRecipientContinue()
        runCurrent()
        vm.onAmountContinue()
        runCurrent()

        // Nothing is skipped: the person lands on the review, and the reminder waits until the payment is sent.
        val review = vm.step.value as SendStep.Review
        assertEquals(alice, review.recipient)
        assertEquals(five, review.amount)
        assertEquals(1, schedule.transfers.value.size)
    }

    @Test
    fun aReminderOfAnotherNetworkIsIgnored() = test {
        val other = planned(chainId = network.chainId + 1)
        val vm = viewModel(FakeScheduled(listOf(other)), opened = "plan-1")
        runCurrent()
        assertEquals("", (vm.step.value as SendStep.Recipient).text)
    }

    @Test
    fun anUnknownReminderIsIgnored() = test {
        val vm = viewModel(FakeScheduled(listOf(planned())), opened = "no-such-id")
        runCurrent()
        assertEquals("", (vm.step.value as SendStep.Recipient).text)
    }

    @Test
    fun schedulingAnOpenedReminderAgainReplacesTheOldOne() = test {
        val schedule = FakeScheduled(listOf(planned(at = 5_000L)))
        val vm = viewModel(schedule, opened = "plan-1")
        runCurrent()
        vm.onRecipientContinue()
        runCurrent()
        vm.onAmountContinue()
        runCurrent()

        vm.onSchedule(at = 20_000L, remindersOn = true)
        runCurrent()

        // One reminder, at the new time: moving a payment must not leave the old reminder behind.
        val left = schedule.transfers.value.single()
        assertEquals(20_000L, left.at)
        assertTrue(left.id != "plan-1")
    }

    @Test
    fun aFailedReplacementKeepsBothRatherThanLosingTheOldOne() = test {
        val schedule = FakeScheduled(listOf(planned(at = 5_000L)))
        val vm = viewModel(schedule, opened = "plan-1")
        runCurrent()
        vm.onRecipientContinue()
        runCurrent()
        vm.onAmountContinue()
        runCurrent()

        schedule.failWrites = true
        vm.onSchedule(at = 20_000L, remindersOn = true)
        runCurrent()

        // The new one could not be saved, so the old reminder is untouched and the review stays.
        assertEquals(listOf("plan-1"), schedule.transfers.value.map { it.id })
        assertTrue(vm.step.value is SendStep.Review)
    }
}
