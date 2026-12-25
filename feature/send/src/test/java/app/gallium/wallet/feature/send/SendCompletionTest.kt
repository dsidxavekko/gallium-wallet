package app.gallium.wallet.feature.send

import org.junit.Assert.assertFalse
import app.gallium.wallet.core.data.Repeat
import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.ReceiptStatus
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
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A payment all the way through [SendViewModel]: PIN, signing, the five-second countdown, broadcast. The signer and
 * the node are fakes, so nothing real is signed or sent; what is checked is what the screen and the bookkeeping do
 * with the result, above all that a reminder is removed only once its payment really went out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendCompletionTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = false)
    private val tempFiles = mutableListOf<File>()
    private val five = Asset.USDC.parse("5")!!
    private val phrase = checkNotNull(SeedPhrase.parse("test test test test test test test test test test test junk"))
    private val pin = "482915"

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    /** A node that takes (or refuses) what is broadcast and counts it. */
    private class Node(
        network: ArcNetwork,
        val refuses: Boolean = false,
        /** When given, a broadcast waits for it: the payment is on its way for as long as the test likes. */
        val gate: CompletableDeferred<Unit>? = null,
    ) : ChainRpc by FundedRpc(network) {
        var broadcasts = 0

        override suspend fun sendRawTransaction(raw: ByteArray): String {
            if (refuses) throw ChainException("insufficient funds", rejectedByNode = true)
            broadcasts++
            gate?.await()
            return HASH
        }

        override suspend fun receiptStatus(hash: String) = ReceiptStatus.Success
    }

    private class Flow(
        val vm: SendViewModel,
        val node: Node,
        val schedule: FakeScheduled,
        val signed: MutableList<Eip1559Transaction>,
        val savedState: SavedStateHandle,
    )

    private fun flow(
        node: Node = Node(network),
        schedule: FakeScheduled = FakeScheduled(listOf(planned())),
        savedState: SavedStateHandle = SavedStateHandle(mapOf(SendViewModel.SCHEDULED_ARG to "plan-1")),
        onSign: () -> Unit = {},
        big: Int? = null,
    ): Flow {
        val vault = object : SeedVault by FakeVault(owner) {
            override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> =
                if (String(pin) == this@SendCompletionTest.pin) PinCheck.Ok(phrase) else PinCheck.Wrong(freeAttemptsLeft = 4)
            override fun isBiometricsEnabled() = false
            override fun pinLockoutRemaining() = 0L
        }
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signed = mutableListOf<Eip1559Transaction>()
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction {
                signed += tx
                onSign()
                return SignedTransaction(byteArrayOf(1, 2, 3), HASH)
            }
        }
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val vm = SendViewModel(
            savedState = savedState,
            seedVault = vault,
            rpc = node,
            balances = AssetBalances(node),
            planner = TransactionPlanner(node),
            previewer = TransactionPreviewer(network, TransactionSimulator(node), TokenReader(node), UnavailableExplorerApi, TokenInspector(network, node, UnavailableExplorerApi)),
            sender = TransactionSender(signer, node) { },
            contactBook = FakeContacts(),
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, dispatcher),
            scheduledTransfers = schedule,
            noteRecipients = NoteRecipients(node, UnavailableExplorerApi, network),
            paymentNotes = FakeNotes(),
            addressRiskApi = ControlledRiskApi(isAvailable = false),
            profile = ActiveProfile(),
            settings = FakeSettings(big),
        )
        dispatcher.scheduler.runCurrent()
        return Flow(vm, node, schedule, signed, savedState)
    }

    /** What a new process is given back: the same saved values, in a new handle. */
    private fun SavedStateHandle.afterProcessDeath() = SavedStateHandle(keys().associateWith { get<Any?>(it) })

    private fun planned() = ScheduledTransfer("plan-1", network.chainId, Asset.USDC, alice, five, 5_000L)

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    /** The PIN check and the signing run on real threads: wait for them, letting the test dispatcher deliver the results. */
    private fun TestScope.await(what: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for $what" }
            Thread.sleep(5)
            runCurrent()
        }
    }

    /** From the opened reminder to the PIN pad, typing the PIN. */
    private fun TestScope.approve(f: Flow, typed: String = pin, amount: String? = null) {
        runCurrent()
        f.vm.onRecipientContinue()
        runCurrent()
        amount?.let { f.vm.onAmountChanged(it) }
        f.vm.onAmountContinue()
        runCurrent()
        assertTrue(f.vm.step.value is SendStep.Review)
        assertTrue(f.vm.onApprove())
        f.vm.approval.startPin()
        typed.forEach { f.vm.approval.onDigit(it) }
    }

    @Test
    fun aSentReminderIsRemovedOnlyAfterThePaymentWentOut() = test {
        val f = flow()
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        // Signed, but not sent: the reminder still waits, and the person can still change their mind.
        assertEquals(0, f.node.broadcasts)
        assertEquals(1, f.schedule.transfers.value.size)

        advanceTimeBy(5_000)
        runCurrent()
        val done = f.vm.step.value as SendStep.Done
        assertEquals(HASH, done.result.hash)
        assertEquals(1, f.node.broadcasts)
        assertEquals(0, f.schedule.transfers.value.size)
    }

    @Test
    fun leavingDuringThePinCheckSendsNothing() = test {
        val f = flow()
        approve(f)
        f.vm.onLeftApp()
        // The check finishes on its own thread; its answer must approve nothing.
        repeat(100) {
            Thread.sleep(5)
            runCurrent()
        }
        advanceTimeBy(10_000)

        assertTrue(f.vm.step.value is SendStep.Review)
        assertEquals(0, f.signed.size)
        assertEquals(0, f.node.broadcasts)
    }

    @Test
    fun leavingDuringSigningDropsTheSignature() = test {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val f = flow(onSign = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
        })
        approve(f)
        await("signing") { started.count == 0L }
        f.vm.onLeftApp()
        release.countDown()
        await("the review") { f.vm.step.value is SendStep.Review }
        advanceTimeBy(10_000)

        assertTrue(f.vm.step.value is SendStep.Review)
        assertEquals(0, f.node.broadcasts)
    }

    @Test
    fun leavingOnceThePaymentIsGoingOutLetsItFinish() = test {
        val gate = CompletableDeferred<Unit>()
        val f = flow(node = Node(network, gate = gate))
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()

        f.vm.onLeftApp()
        gate.complete(Unit)
        runCurrent()

        assertTrue(f.vm.step.value is SendStep.Done)
    }

    @Test
    fun aPaymentBeingSentDoesNotComeBackAsUnsentAfterProcessDeath() = test {
        val f = flow(node = Node(network, gate = CompletableDeferred()))
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(SendStep.Sending, f.vm.step.value)

        val again = flow(savedState = f.savedState.afterProcessDeath())

        val step = again.vm.step.value as SendStep.Failed
        assertTrue(step.interrupted)
        assertEquals(SendFailure.Unknown, step.result.reason)
        assertTrue(step.result.explorerUrl!!.endsWith(HASH))
    }

    @Test
    fun theArgumentsOfAFinishedPaymentDoNotFillSendAgain() = test {
        // Refused by the node, so the reminder is still saved and nothing is in doubt.
        val f = flow(node = Node(network, refuses = true))
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(f.vm.step.value is SendStep.Failed)

        val again = flow(savedState = f.savedState.afterProcessDeath())

        assertEquals(SendStep.Recipient("", RecipientCheck.Empty), again.vm.step.value)
    }

    @Test
    fun whatIsSignedIsWhatTheReviewShowed() = test {
        val f = flow()
        runCurrent()
        f.vm.onRecipientContinue()
        runCurrent()
        f.vm.onAmountChanged("4")
        f.vm.onAmountContinue()
        runCurrent()
        val review = f.vm.step.value as SendStep.Review
        assertTrue(f.vm.onApprove())
        f.vm.approval.startPin()
        pin.forEach { f.vm.approval.onDigit(it) }
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        // USDC goes natively: the signed recipient and value are exactly the review's recipient and amount (18 digits).
        val tx = f.signed.single()
        assertEquals(review.recipient, tx.to)
        assertEquals(alice, tx.to)
        assertEquals(review.amount.units, tx.value)
        assertEquals(Asset.USDC.parse("4")!!.units, tx.value)
        assertEquals(network.chainId, tx.chainId)
    }

    @Test
    fun aReminderStaysWhenThePersonSentADifferentAmount() = test {
        val f = flow()
        approve(f, amount = "4")
        await("the countdown") { f.vm.step.value is SendStep.Countdown }

        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(f.vm.step.value is SendStep.Done)
        assertEquals(1, f.node.broadcasts)
        // $4 went out, not the planned $5: that payment is still waiting.
        assertEquals(1, f.schedule.transfers.value.size)
        // ...and Done says so, with a way to remove it, so it isn't paid twice by mistake.
        val done = f.vm.step.value as SendStep.Done
        assertEquals(planned(), done.reminderLeft)
        f.vm.onRemoveReminder()
        runCurrent()
        assertEquals(0, f.schedule.transfers.value.size)
        assertEquals(null, (f.vm.step.value as SendStep.Done).reminderLeft)
    }

    @Test
    fun theSamePaymentLeavesNoReminderNotice() = test {
        val f = flow()
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(null, (f.vm.step.value as SendStep.Done).reminderLeft)
    }

    @Test
    fun cancellingTheCountdownSendsNothingAndKeepsTheReminder() = test {
        val f = flow()
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }

        f.vm.onCancelCountdown()
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(f.vm.step.value is SendStep.Review)
        assertEquals(0, f.node.broadcasts)
        assertEquals(1, f.schedule.transfers.value.size)
    }

    @Test
    fun aRefusedPaymentKeepsTheReminder() = test {
        val f = flow(node = Node(network, refuses = true))
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }

        advanceTimeBy(5_000)
        runCurrent()
        val failed = f.vm.step.value as SendStep.Failed
        assertEquals(SendFailure.NotSent, failed.result.reason)
        assertEquals(1, f.schedule.transfers.value.size)
    }

    @Test
    fun aWrongPinSignsNothing() = test {
        val f = flow()
        approve(f, typed = "111111")
        await("the PIN check") { f.vm.approval.state.value.let { it is app.gallium.wallet.core.data.SigningApproval.State.Pin && it.message != null } }
        assertTrue(f.vm.step.value is SendStep.Review)
        assertEquals(0, f.node.broadcasts)
    }

    private companion object {
        val HASH = "0x" + "ab".repeat(32)
    }

    @Test
    fun aMonthlyReminderComesBackAfterThePayment() = test {
        val f = flow(schedule = FakeScheduled(listOf(planned().copy(repeat = Repeat.Monthly(1)))))
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(f.vm.step.value is SendStep.Done)
        val next = f.schedule.transfers.value.single()
        assertTrue("a new reminder, so it is announced again", next.id != "plan-1")
        assertTrue(next.at > System.currentTimeMillis())
        assertEquals(Repeat.Monthly(1), next.repeat)
        assertEquals(five, next.amount)
    }

    @Test
    fun aBigPaymentIsNotApprovedWithoutItsOwnYes() = test {
        val f = flow(big = 5)
        runCurrent()
        f.vm.onRecipientContinue()
        runCurrent()
        f.vm.onAmountContinue()
        runCurrent()
        assertTrue((f.vm.step.value as SendStep.Review).big)
        assertFalse(f.vm.onApprove())
        assertTrue(f.vm.onApprove(confirmed = true))
    }

    @Test
    fun aSmallerPaymentIsNotAskedAboutTwice() = test {
        val f = flow(big = 6)
        runCurrent()
        f.vm.onRecipientContinue()
        runCurrent()
        f.vm.onAmountContinue()
        runCurrent()
        assertFalse((f.vm.step.value as SendStep.Review).big)
        assertTrue(f.vm.onApprove())
    }

    @Test
    fun aConfirmedPaymentHasAReceiptWithoutTheOwnAddress() = test {
        val f = flow()
        approve(f)
        await("the countdown") { f.vm.step.value is SendStep.Countdown }
        advanceTimeBy(5_000)
        runCurrent()
        val done = f.vm.step.value as SendStep.Done
        val receipt = f.vm.receipt(done)!!
        assertEquals(alice, receipt.person)
        assertEquals(five, receipt.amount)
        assertTrue(receipt.sent)
        assertEquals(null, f.vm.receipt(done.copy(result = done.result.copy(confirmed = false))))
    }
}
