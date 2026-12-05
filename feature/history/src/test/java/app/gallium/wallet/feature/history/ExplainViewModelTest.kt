package app.gallium.wallet.feature.history

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.CallExplainApi
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteReader
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.PaymentNotes
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.SeedVault
import java.io.File
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "Explain this" in the details: offered only for the wallet's own contract calls, sent only on a tap, kept per hash. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplainViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val network = ArcNetwork.TESTNET
    private val owner = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val router = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val friend = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val fee = TokenAmount(BigInteger("420000000000000"), 18)
    private val tempFiles = mutableListOf<File>()

    private val called = "0x" + "c1".repeat(32)
    private val approved = "0x" + "a1".repeat(32)
    private val revoked = "0x" + "e1".repeat(32)
    private val sent = "0x" + "51".repeat(32)
    private val received = "0x" + "4e".repeat(32)

    private fun tx(hash: String, from: EvmAddress, to: EvmAddress, input: ByteArray, value: Long = 0, time: Long = 1_700_000_000) =
        ExplorerTx(hash, from, to, TokenAmount(BigInteger.valueOf(value), 18), input, fee, false, time, null)

    private val txs = listOf(
        tx(called, owner, router, byteArrayOf(0x12, 0x34, 0x56, 0x78)),
        tx(approved, owner, Usdc.ERC20_ADDRESS, Erc20.approve(router, BigInteger.valueOf(5_000_000))),
        tx(revoked, owner, Usdc.ERC20_ADDRESS, Erc20.approve(router, BigInteger.ZERO)),
        tx(sent, owner, friend, ByteArray(0), value = 1_000_000_000_000_000_000),
        tx(received, friend, owner, ByteArray(0), value = 2_000_000_000_000_000_000),
    )

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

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

    private inner class Explorer : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress): String? = null
        override suspend fun transactions(address: EvmAddress) = txs
        override suspend fun tokenTransfers(address: EvmAddress) = emptyList<app.gallium.wallet.core.chain.ExplorerTokenTransfer>()
        override suspend fun tokenHolders(token: EvmAddress) = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress) = error("unused")
        override suspend fun isVerified(contract: EvmAddress) = error("unused")
    }

    private inner class Vault : SeedVault {
        override fun hasWallet() = true
        override fun address() = owner
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
        override fun pinLockoutRemaining(): Long = 0
        override fun isBiometricsEnabled(): Boolean = false
        override fun biometricCipherForEnroll(): Cipher = error("unused")
        override fun disableBiometrics() = Unit
        override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
        override fun biometricCipherForUnlock(): Cipher? = null
        override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
    }

    private class Contacts : ContactBook {
        override val contacts: StateFlow<List<Contact>> = MutableStateFlow(emptyList())
        override suspend fun save(name: String, address: EvmAddress): SaveContact = error("unused")
        override suspend fun remove(address: EvmAddress) = error("unused")
        override suspend fun markUsed(address: EvmAddress) = Unit
    }

    private class Notes : PaymentNotes {
        override val notes: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())
        override suspend fun awaitLoaded() = Unit
        override suspend fun save(hash: String, text: String) = Unit
    }

    private inner class Rpc : ChainRpc {
        override val network = this@ExplainViewModelTest.network
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("a test must not broadcast")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
    }

    private suspend fun TestScope.viewModel(hash: String, api: CallExplainApi): ActivityDetailsViewModel {
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val cache = File.createTempFile("history", ".enc").also { it.delete(); tempFiles += it }
        val vault = Vault()
        val repository = ActivityRepository(vault, Explorer(), network, cache, identity, { 0L }, dispatcher)
        repository.refresh(force = true)
        testScheduler.runCurrent()
        val vm = ActivityDetailsViewModel(
            savedState = SavedStateHandle(mapOf(ActivityDetailsViewModel.HASH_ARG to hash)),
            repository = repository,
            contactBook = Contacts(),
            network = network,
            seedVault = vault,
            noteReader = object : NoteReader {
                override fun read(phrase: SeedPhrase, payload: ByteArray): String? = null
            },
            paymentNotes = Notes(),
            rpc = Rpc(),
            callExplain = api,
        )
        assertEquals(hash, vm.activity?.hash)
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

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
