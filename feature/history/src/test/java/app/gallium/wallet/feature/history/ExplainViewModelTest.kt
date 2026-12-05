package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.CallExplainApi
import app.gallium.wallet.core.chain.ChainException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Explain this" in the details: offered only for the wallet's own contract calls, sent only on a tap, kept per hash. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplainViewModelTest : DetailsViewModelTestBase() {

    /** Answers from [answers] in order (a null answer is a failure); [gate], when set, holds the answer back. */
    private class FakeExplain(override val isAvailable: Boolean = true, vararg answers: String?) : CallExplainApi {
        val calls = mutableListOf<Pair<String, Long>>()
        private val queue = ArrayDeque(answers.toList())
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun explain(hash: String, chainId: Long): String {
            calls += hash to chainId
            gate?.await()
            return queue.removeFirstOrNull() ?: throw ChainException("server down")
        }
    }

    @Test
    fun offeredForTheWalletsOwnContractCalls() = test {
        for (hash in listOf(called, approved, revoked)) {
            assertEquals(hash, ExplainUi.Offered, viewModel(hash, FakeExplain()).explanation.value)
        }
    }

    @Test
    fun notOfferedForPaymentsSentOrReceived() = test {
        for (hash in listOf(sent, received)) {
            assertEquals(hash, ExplainUi.None, viewModel(hash, FakeExplain()).explanation.value)
        }
    }

    @Test
    fun notOfferedWithoutAServer() = test {
        val api = FakeExplain(isAvailable = false)
        val vm = viewModel(called, api)
        assertEquals(ExplainUi.None, vm.explanation.value)
        vm.explain()
        testScheduler.runCurrent()
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun nothingIsSentBeforeTheTap() = test {
        val api = FakeExplain(true, "It gave XyloRouter a permission.")
        viewModel(approved, api)
        testScheduler.advanceUntilIdle()
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun aTapSendsTheHashAndTheChainAndShowsTheText() = test {
        val api = FakeExplain(true, "It used XyloRouter to swap dollars.")
        api.gate = CompletableDeferred()
        val vm = viewModel(called, api)
        vm.explain()
        testScheduler.runCurrent()
        assertEquals(ExplainUi.Loading, vm.explanation.value)
        assertEquals(listOf(called to network.chainId), api.calls)
        api.gate!!.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(ExplainUi.Explained("It used XyloRouter to swap dollars."), vm.explanation.value)
    }

    @Test
    fun aFailureCanBeRetried() = test {
        val api = FakeExplain(true, null, "It removed XyloRouter's permission.")
        val vm = viewModel(revoked, api)
        vm.explain()
        testScheduler.runCurrent()
        assertEquals(ExplainUi.Failed, vm.explanation.value)
        vm.explain()
        testScheduler.runCurrent()
        assertEquals(ExplainUi.Explained("It removed XyloRouter's permission."), vm.explanation.value)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun anExplanationIsKeptAndNotAskedForAgain() = test {
        val api = FakeExplain(true, "It gave XyloRouter a permission.", "Something else.")
        val vm = viewModel(approved, api)
        vm.explain()
        testScheduler.runCurrent()
        vm.explain()
        testScheduler.runCurrent()
        assertEquals(ExplainUi.Explained("It gave XyloRouter a permission."), vm.explanation.value)
        assertEquals(1, api.calls.size)
    }

    @Test
    fun aSecondTapWhileReadingSendsNothingMore() = test {
        val api = FakeExplain(true, "It used XyloRouter.")
        api.gate = CompletableDeferred()
        val vm = viewModel(called, api)
        vm.explain()
        testScheduler.runCurrent()
        vm.explain()
        testScheduler.runCurrent()
        assertEquals(1, api.calls.size)
    }
}
