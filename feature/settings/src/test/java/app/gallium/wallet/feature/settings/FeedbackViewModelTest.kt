package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.chain.ReportReason
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedbackViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    /** A published BIP-39 test vector: holds no money. */
    private val phrase = "legal winner thank year wave sausage worth useful legal winner thank yellow"

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private class FakeInbox : InboxApi {
        val sent = mutableListOf<Pair<String, String?>>()
        var failWith: Exception? = null
        override val isAvailable = true
        override suspend fun reportAddress(address: EvmAddress, chainId: Long, reason: ReportReason) = Unit
        override suspend fun sendFeedback(text: String, appVersion: String?) {
            failWith?.let { throw it }
            sent += text to appVersion
        }
    }

    /** Only the word check matters: the test vector's words count as BIP-39 words. */
    private inner class Words : HdWalletFactory {
        override fun generate(wordCount: Int): SeedPhrase = error("unused")
        override fun isValid(phrase: SeedPhrase) = error("unused")
        override fun isValidWord(word: String) = word in this@FeedbackViewModelTest.phrase.split(' ')
        override fun suggest(prefix: String, limit: Int) = emptyList<String>()
        override fun address(phrase: SeedPhrase): EvmAddress = error("unused")
    }

    private val inbox = FakeInbox()
    private fun viewModel() = FeedbackViewModel(inbox, Words())

    @Test
    fun blankTextCannotBeSent() = runTest(dispatcher) {
        val vm = viewModel()
        assertFalse(vm.state.value.canSend)
        vm.onTextChange("   \n ")
        assertFalse(vm.state.value.canSend)
        vm.onSend("0.9.5")
        testScheduler.advanceUntilIdle()
        assertTrue(inbox.sent.isEmpty())
        assertEquals(FeedbackStep.Editing, vm.state.value.step)
    }

    @Test
    fun sendsTheTrimmedTextAndTheVersion() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTextChange("  The send button is hard to find.\n")
        assertTrue(vm.state.value.canSend)
        vm.onSend("0.9.5")
        assertEquals(FeedbackStep.Sending, vm.state.value.step)
        assertFalse(vm.state.value.canSend)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("The send button is hard to find." to "0.9.5"), inbox.sent)
        assertEquals(FeedbackStep.Sent, vm.state.value.step)
    }

    @Test
    fun textIsCappedAtTheServerLimit() {
        val vm = viewModel()
        vm.onTextChange("x".repeat(InboxApi.FEEDBACK_MAX + 50))
        assertEquals(InboxApi.FEEDBACK_MAX, vm.state.value.text.length)
    }

    @Test
    fun aFailureKeepsTheTextAndAllowsARetry() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTextChange("It crashed")
        inbox.failWith = ChainException("offline")
        vm.onSend(null)
        testScheduler.advanceUntilIdle()
        assertTrue(vm.state.value.failed)
        assertEquals("It crashed", vm.state.value.text)
        assertEquals(FeedbackStep.Editing, vm.state.value.step)
        assertTrue(vm.state.value.canSend)

        inbox.failWith = null
        vm.onSend(null)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("It crashed" to null), inbox.sent)
        assertEquals(FeedbackStep.Sent, vm.state.value.step)
        assertFalse(vm.state.value.failed)
    }

    @Test
    fun editingClearsTheFailure() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTextChange("It crashed")
        inbox.failWith = ChainException("offline")
        vm.onSend(null)
        testScheduler.advanceUntilIdle()
        vm.onTextChange("It crashed again")
        assertFalse(vm.state.value.failed)
    }

    @Test
    fun aRecoveryPhraseIsNeverSent() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTextChange("Is this safe? $phrase")
        assertTrue(vm.state.value.looksSecret)
        assertFalse(vm.state.value.canSend)
        vm.onSend("0.9.5")
        testScheduler.advanceUntilIdle()
        assertTrue(inbox.sent.isEmpty())
        assertEquals(FeedbackStep.Editing, vm.state.value.step)
    }

    @Test
    fun aPrivateKeyIsNeverSent() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTextChange("0x4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318")
        assertTrue(vm.state.value.looksSecret)
        vm.onSend("0.9.5")
        testScheduler.advanceUntilIdle()
        assertTrue(inbox.sent.isEmpty())
    }

    @Test
    fun removingTheSecretAllowsSendingAgain() {
        val vm = viewModel()
        vm.onTextChange(phrase)
        assertTrue(vm.state.value.looksSecret)
        vm.onTextChange("Never mind, the app is fine.")
        assertFalse(vm.state.value.looksSecret)
        assertTrue(vm.state.value.canSend)
    }
}
