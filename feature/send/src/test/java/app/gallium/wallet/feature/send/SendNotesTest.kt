package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TokenInspector
import app.gallium.wallet.core.chain.TokenReader
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionSimulator
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.SignedTransactionFields
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.PaymentNotes
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Payment notes in [SendViewModel]: whether a note can be written (the recipient's key is found on the chain), what goes
 * into the transaction, and what the sender keeps. The recipient is the key 0x11…11 of an ethers.js signed transaction,
 * so its key really is recoverable; the notes themselves are only checked by their shape (they are sealed for that key).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendNotesTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val stranger = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = true)
    private val tempFiles = mutableListOf<File>()
    private val phrase = checkNotNull(SeedPhrase.parse("test test test test test test test test test test test junk"))
    private val pin = "482915"
    private val hash = "0x" + "ab".repeat(32)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val signedByAlice = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = hex("1563915e194d8cfba1943570603f7606a3115508"), value = BigInteger("500000000000000000"),
        data = hex("474e01deadbeef"), hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    private fun aliceSent() = ExplorerTx("0x" + "aa".repeat(32), alice, alice, TokenAmount.zero(18), ByteArray(0), TokenAmount.zero(18), false, 1_700_000_000, null)

    /** The chain: it serves Alice's signed transaction and takes whatever is broadcast. */
    private inner class Node : ChainRpc by FundedRpc(network) {
        override suspend fun signedTransaction(hash: String) = signedByAlice
        override suspend fun sendRawTransaction(raw: ByteArray) = this@SendNotesTest.hash
        override suspend fun receiptStatus(hash: String) = ReceiptStatus.Success
    }

    /** Alice has sent a transaction (so her key is findable) when [aliceHasSigned]; the explorer fails when [down]. */
    private inner class Explorer(val aliceHasSigned: Boolean, val down: Boolean = false) : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress) = error("unused")
        override suspend fun transactions(address: EvmAddress) = error("unused")
        override suspend fun sentTransactions(address: EvmAddress) = when {
            down -> throw ChainException("down")
            aliceHasSigned && address == alice -> listOf(aliceSent())
            else -> emptyList()
        }
        override suspend fun tokenTransfers(address: EvmAddress) = error("unused")
        override suspend fun tokenHolders(token: EvmAddress) = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress) = error("unused")
        override suspend fun isVerified(contract: EvmAddress) = error("unused")
    }

    private class RecordingNotes : PaymentNotes {
        val saved = mutableMapOf<String, String>()
        override val notes: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())
        override suspend fun awaitLoaded() = Unit
        override suspend fun save(hash: String, text: String) { saved[hash] = text }
    }

    private class Harness(val vm: SendViewModel, val notes: RecordingNotes)

    private fun harness(
        explorer: ExplorerApi = Explorer(aliceHasSigned = true),
        savedState: SavedStateHandle = SavedStateHandle(),
    ): Harness {
        val node = Node()
        val vault = object : SeedVault by FakeVault(owner) {
            override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> =
                if (String(pin) == this@SendNotesTest.pin) PinCheck.Ok(phrase) else PinCheck.Wrong(freeAttemptsLeft = 4)
            override fun isBiometricsEnabled() = false
            override fun pinLockoutRemaining() = 0L
        }
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction) = SignedTransaction(byteArrayOf(1, 2, 3), hash)
        }
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val notes = RecordingNotes()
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
            scheduledTransfers = FakeScheduled(),
            noteRecipients = NoteRecipients(node, explorer, network),
            paymentNotes = notes,
            addressRiskApi = ControlledRiskApi(isAvailable = false),
            profile = ActiveProfile(),
            settings = FakeSettings(),
        )
        dispatcher.scheduler.runCurrent()
        return Harness(vm, notes)
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    /** Recipient entered, Continue and "Add a note" pressed: the amount step, after the key lookup. */
    private fun TestScope.toAmount(vm: SendViewModel, to: EvmAddress = alice): SendStep.Amount {
        vm.onRecipientChanged(to.checksummed)
        vm.onRecipientContinue()
        vm.onAddNote()
        runCurrent()
        return vm.step.value as SendStep.Amount
    }

    private fun TestScope.toReview(vm: SendViewModel, note: String?, to: EvmAddress = alice): SendStep.Review {
        toAmount(vm, to)
        if (note != null) vm.onNoteChanged(note)
        vm.onAmountChanged("5")
        vm.onAmountContinue()
        runCurrent()
        return vm.step.value as SendStep.Review
    }

    private val noteHeader = byteArrayOf(0x47, 0x4e, 0x01)

    @Test
    fun aNoteCanBeWrittenWhenTheRecipientsKeyIsOnTheChain() = test {
        val h = harness()
        assertEquals(NoteAvailability.Ready, toAmount(h.vm).noteAvailability)
    }

    @Test
    fun theNoteGoesIntoTheTransferSealedForTheRecipient() = test {
        val review = toReview(harness().vm, note = "Thanks for lunch")
        assertEquals("Thanks for lunch", review.note)
        // Sealed, not plain: the transaction carries the note format's header and none of the text.
        assertArrayEquals(noteHeader, review.quote.data.copyOfRange(0, 3))
        assertTrue(review.quote.data.size > NoteCipher.MAX_CHARS / 2)
        assertTrue(String(review.quote.data, Charsets.ISO_8859_1).contains("Thanks for lunch").not())
        assertEquals(alice, review.quote.to)
    }

    @Test
    fun aRecipientWhoNeverSignedAnythingCannotGetANote() = test {
        val h = harness(Explorer(aliceHasSigned = false))
        assertEquals(NoteAvailability.NotYet, toAmount(h.vm).noteAvailability)
    }

    /** Presses Continue with 5 USDC on the amount step, note and all. */
    private fun TestScope.continueWithFive(vm: SendViewModel): SendStep {
        vm.onAmountChanged("5")
        vm.onAmountContinue()
        runCurrent()
        return vm.step.value
    }

    @Test
    fun aNoteThatCannotBeSentIsSaidBeforeAnythingIsSigned() = test {
        val h = harness(Explorer(aliceHasSigned = false))
        toAmount(h.vm)
        h.vm.onNoteChanged("hello")

        val held = continueWithFive(h.vm) as SendStep.Amount
        assertEquals(AmountError.NoteNotPossible, held.error)
        assertEquals("hello", held.note)

        h.vm.onNoteChanged("")
        val review = continueWithFive(h.vm) as SendStep.Review
        assertNull(review.note)
        assertEquals(0, review.quote.data.size)
    }

    @Test
    fun aBrokenExplorerMeansNoNoteButTheSendStillWorks() = test {
        val h = harness(Explorer(aliceHasSigned = true, down = true))
        assertEquals(NoteAvailability.Failed, toAmount(h.vm).noteAvailability)
        val review = continueWithFive(h.vm) as SendStep.Review
        assertEquals(0, review.quote.data.size)
    }

    @Test
    fun theKeyIsNotAskedForUntilTheNoteIsWanted() = test {
        var asked = 0
        val counting = object : ExplorerApi by Explorer(aliceHasSigned = true) {
            override suspend fun sentTransactions(address: EvmAddress) = listOf(aliceSent()).also { asked++ }
        }
        val h = harness(counting)
        h.vm.onRecipientChanged(alice.checksummed)
        h.vm.onRecipientContinue()
        runCurrent()
        val review = continueWithFive(h.vm)

        assertTrue(review is SendStep.Review)
        assertEquals(0, asked)
    }

    @Test
    fun aRestoredNoteWaitsForTheKeyAndIsSent() = test {
        val answer = CompletableDeferred<Unit>()
        val slow = object : ExplorerApi by Explorer(aliceHasSigned = true) {
            override suspend fun sentTransactions(address: EvmAddress): List<ExplorerTx> {
                answer.await()
                return listOf(aliceSent())
            }
        }
        val saved = SavedStateHandle(
            mapOf("draft_to" to alice.checksummed, "draft_asset" to "USDC", "draft_text" to "5", "draft_note" to "hello"),
        )
        val h = harness(slow, saved)
        h.vm.onRecipientContinue()
        runCurrent()

        // Continue while the key is still being looked up: the note must not be left behind.
        h.vm.onAmountContinue()
        runCurrent()
        assertTrue(h.vm.step.value is SendStep.Amount)

        answer.complete(Unit)
        runCurrent()
        h.vm.onAmountContinue()
        runCurrent()
        assertEquals("hello", (h.vm.step.value as SendStep.Review).note)
    }

    @Test
    fun theLookUpForARecipientThatWasLeftIsDropped() = test {
        var cancelled = false
        val slow = object : ExplorerApi by Explorer(aliceHasSigned = true) {
            override suspend fun sentTransactions(address: EvmAddress): List<ExplorerTx> = try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        val h = harness(slow)
        toAmount(h.vm)
        h.vm.onBack()
        runCurrent()

        assertTrue(cancelled)
    }

    @Test
    fun aNoteSurvivesGoingBackToTheSameRecipient() = test {
        val h = harness()
        toAmount(h.vm)
        h.vm.onNoteChanged("hello")
        h.vm.onBack()
        h.vm.onRecipientContinue()
        runCurrent()

        assertEquals("hello", (h.vm.step.value as SendStep.Amount).note)
    }

    @Test
    fun backingOutOfTheTestTransferKeepsTheNote() = test {
        val h = harness()
        toAmount(h.vm)
        h.vm.onNoteChanged("hello")
        h.vm.onAmountChanged("60")
        h.vm.onAmountContinue()
        runCurrent()
        h.vm.onSendTestFirst()
        runCurrent()
        assertTrue((h.vm.step.value as SendStep.Review).isTest)

        h.vm.onBack()
        runCurrent()

        assertEquals("hello", (h.vm.step.value as SendStep.Amount).note)
    }

    @Test
    fun noNoteToYourself() = test {
        val h = harness()
        assertEquals(NoteAvailability.Unavailable, toAmount(h.vm, to = owner).noteAvailability)
    }

    @Test
    fun aKeyThatBelongsToSomeoneElseIsNotUsed() = test {
        // The explorer says Alice's transaction is the stranger's: its signature gives Alice's key, which hashes to another address.
        val lying = object : ExplorerApi by Explorer(aliceHasSigned = true) {
            override suspend fun sentTransactions(address: EvmAddress) = listOf(aliceSent().copy(from = address))
        }
        assertEquals(NoteAvailability.NotYet, toAmount(harness(lying).vm, to = stranger).noteAvailability)
    }

    @Test
    fun aNoteIsOneShortLine() = test {
        val h = harness()
        toAmount(h.vm)
        h.vm.onNoteChanged("  first\n\nsecond   line ")
        assertEquals("first second line ", (h.vm.step.value as SendStep.Amount).note)
        h.vm.onNoteChanged("x".repeat(NoteCipher.MAX_CHARS + 30))
        assertEquals(NoteCipher.MAX_CHARS, (h.vm.step.value as SendStep.Amount).note.length)
    }

    @Test
    fun aBlankNoteIsNoNote() = test {
        val review = toReview(harness().vm, note = "   ")
        assertNull(review.note)
        assertEquals(0, review.quote.data.size)
    }

    @Test
    fun theSenderKeepsTheTextOfASentNote() = test {
        val h = harness()
        toReview(h.vm, note = "Thanks for lunch")
        assertTrue(h.vm.onApprove())
        h.vm.approval.startPin()
        pin.forEach { h.vm.approval.onDigit(it) }
        // The PIN check and the signing run on real threads.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (h.vm.step.value !is SendStep.Countdown) {
            check(System.nanoTime() < deadline) { "Timed out waiting for the countdown" }
            Thread.sleep(5)
            runCurrent()
        }
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(h.vm.step.value is SendStep.Done)
        assertEquals("Thanks for lunch", h.notes.saved[hash])
    }
}
