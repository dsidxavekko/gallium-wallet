package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ExplorerPage
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ApprovalEvent
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import javax.crypto.Cipher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityRepositoryTest {

    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val friend = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val file = File(Files.createTempDirectory("history").toFile(), "history.enc")
    private var clock = 100_000L

    private object PlainSealer : Sealer {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    private class Explorer : ExplorerApi {
        var calls = 0
        var busy = false
        val transfers = ArrayList<ExplorerTokenTransfer>()
        val sent = ArrayList<ExplorerTx>()
        var sentFails = false
        var whileLoading: (() -> Unit)? = null
        override suspend fun sentTransactions(address: EvmAddress): List<ExplorerTx> {
            if (sentFails) throw ChainException("429", rateLimited = true)
            return sent.toList()
        }
        override suspend fun approvalEvents(owner: EvmAddress) = emptyList<ApprovalEvent>()
        override suspend fun contractName(address: EvmAddress): String? = null
        override suspend fun transactions(address: EvmAddress): List<ExplorerTx> {
            calls++
            whileLoading?.invoke()
            if (busy) throw ChainException("429", rateLimited = true)
            return emptyList()
        }
        override suspend fun tokenTransfers(address: EvmAddress) = transfers.toList()
        override suspend fun tokenHolders(token: EvmAddress): List<app.gallium.wallet.core.chain.TokenHolder> = error("unused")
        override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
    }

    private fun incoming(hash: String, cents: Long) =
        ExplorerTokenTransfer(hash, friend, owner, Usdc.ERC20_ADDRESS, "USDC", 6, BigInteger.valueOf(cents * 10_000), clock / 1000)

    private fun TestScope.repository(explorer: Explorer) =
        ActivityRepository(Vault(owner), explorer, ArcNetwork.TESTNET, file, PlainSealer, { clock }, StandardTestDispatcher(testScheduler))

    @Test
    fun automaticRefreshesWaitBetweenRequests() = runTest {
        val explorer = Explorer().apply { transfers += incoming("0x01", 150) }
        val repo = repository(explorer)
        repo.refresh()
        assertEquals(1, repo.state.value.items!!.size)
        repo.refresh()
        assertEquals(1, explorer.calls)
        repo.refresh(force = true)
        assertEquals(2, explorer.calls)
        clock += ActivityRepository.MIN_INTERVAL_MS
        repo.refresh()
        assertEquals(3, explorer.calls)
        repo.invalidate()
        repo.refresh()
        assertEquals(4, explorer.calls)
    }

    private fun payment(hash: String, to: EvmAddress) = ExplorerTx(
        hash, owner, to, TokenAmount(BigInteger.ONE, 18), ByteArray(0), TokenAmount.zero(18), false, clock / 1000, null,
    )

    @Test
    fun somethingSentWhileTheExplorerAnswersIsAskedForAgain() = runTest {
        val explorer = Explorer()
        val repo = repository(explorer)
        explorer.whileLoading = { repo.invalidate() }
        repo.refresh()
        explorer.whileLoading = null
        repo.refresh()
        assertEquals(2, explorer.calls)
    }

    @Test
    fun aPastRecipientStaysKnownAfterNewerEntriesPushThePaymentOut() = runTest {
        val explorer = Explorer().apply { sent += payment("0x01", friend) }
        val repo = repository(explorer)
        repo.refresh()
        assertEquals(setOf(friend), repo.state.value.recipients)
        explorer.sent.clear()
        explorer.transfers += incoming("0x02", 1)
        repo.refresh(force = true)
        assertEquals(listOf("0x02"), repo.state.value.items!!.map { it.hash })
        assertEquals(setOf(friend), repo.state.value.recipients)
        assertTrue(repo.state.value.knownFromHistory().any { it.address == friend && it.source == KnownAddress.Source.SentTo })

        // Kept in the file too: a new process knows it before the explorer answers.
        explorer.busy = true
        val restarted = repository(explorer)
        restarted.refresh()
        assertEquals(setOf(friend), restarted.state.value.recipients)
    }

    @Test
    fun theHistoryStandsWithoutTheListOfOwnTransactions() = runTest {
        val explorer = Explorer().apply {
            sentFails = true
            transfers += incoming("0x01", 150)
        }
        val repo = repository(explorer)
        repo.refresh()
        assertEquals(1, repo.state.value.items!!.size)
        assertNull(repo.state.value.problem)
    }

    @Test
    fun theNoteOfAReceivedTokenIsKeptOnceRead() = runTest {
        val note = "0x474e01" + "00".repeat(125)
        val explorer = Explorer().apply { transfers += incoming("0x01", 150) }
        val repo = repository(explorer)
        repo.refresh()
        repo.keepNote("0x01", note)
        assertEquals(note, repo.state.value.items!!.single().note)
        repo.refresh(force = true)
        assertEquals(note, repo.state.value.items!!.single().note)

        explorer.busy = true
        val restarted = repository(explorer)
        restarted.refresh()
        assertEquals(note, restarted.state.value.items!!.single().note)
    }

    @Test
    fun aNetworkWithoutExplorerAccessSaysSoAndAsksNothing() = runTest {
        val explorer = Explorer()
        val repo = ActivityRepository(
            Vault(owner), explorer, ArcNetwork.MAINNET.copy(explorerApiAvailable = false), file, PlainSealer, { clock }, StandardTestDispatcher(testScheduler),
        )
        repo.refresh()
        repo.refresh(force = true)
        assertEquals(0, explorer.calls)
        assertEquals(true, repo.state.value.unavailable)
        assertEquals(emptyList<Activity>(), repo.state.value.items)
        assertNull(repo.state.value.problem)
    }

    @Test
    fun aBusyExplorerKeepsTheListAndSaysSo() = runTest {
        val explorer = Explorer().apply { transfers += incoming("0x01", 150) }
        val repo = repository(explorer)
        repo.refresh()
        explorer.busy = true
        repo.refresh(force = true)
        assertEquals(ActivityState.Problem.Busy, repo.state.value.problem)
        assertEquals(1, repo.state.value.items!!.size)
    }

    @Test
    fun theCacheShowsHistoryBeforeTheNetworkAnswers() = runTest {
        repository(Explorer().apply { transfers += incoming("0x01", 150) }).refresh()
        val offline = Explorer().apply { busy = true }
        val repo = repository(offline)
        assertNull(repo.state.value.items)
        repo.refresh()
        assertEquals("0x01", repo.state.value.items!!.single().hash)
        assertEquals(friend, (repo.find("0x01")!!.kind as Activity.Kind.Received).from)
    }

    @Test
    fun theDecoyKeepsItsHistoryInMemoryOnly() = runTest {
        val explorer = Explorer().apply { transfers += incoming("0x01", 150) }
        val profile = MutableStateFlow(WalletProfile.DECOY)
        val repo = ActivityRepository(
            Vault(owner), explorer, ArcNetwork.TESTNET, { file }, PlainSealer, { clock }, StandardTestDispatcher(testScheduler), profile,
        )
        repo.refresh()
        assertEquals("0x01", repo.state.value.items!!.single().hash)
        // A file next to the PIN vault would show that a second wallet exists.
        assertFalse(file.exists())

        profile.value = WalletProfile.REAL
        testScheduler.advanceUntilIdle()
        repo.refresh()
        assertTrue(file.exists())
    }

    /** A sealer whose Keystore key is unavailable for the first [failures] opens. */
    private class FlakySealer(var failures: Int) : Sealer {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray): ByteArray {
            if (failures > 0) {
                failures--
                throw java.security.GeneralSecurityException("Keystore busy")
            }
            return sealed
        }
    }

    @Test
    fun aCacheThatFailedToOpenOnceIsTriedAgain() = runTest {
        repository(Explorer().apply { transfers += incoming("0x01", 150) }).refresh()
        val repo = ActivityRepository(Vault(owner), Explorer().apply { busy = true }, ArcNetwork.TESTNET, file, FlakySealer(1), { clock }, StandardTestDispatcher(testScheduler))
        repo.refresh()
        assertNull(repo.state.value.items)
        repo.refresh(force = true)
        assertEquals("0x01", repo.state.value.items!!.single().hash)
    }

    internal class Vault(private val address: EvmAddress) : SeedVault {
        override fun hasWallet() = true
        override fun address() = address
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
        override fun pinLockoutRemaining(): Long = error("unused")
        override fun isBiometricsEnabled(): Boolean = error("unused")
        override fun biometricCipherForEnroll(): Cipher = error("unused")
        override fun disableBiometrics() = Unit
        override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
        override fun biometricCipherForUnlock(): Cipher? = error("unused")
        override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
    }

    /** Two pages of each list, two entries a page. */
    private class PagedExplorer(private val pages: List<List<ExplorerTokenTransfer>>, private val base: Explorer = Explorer()) : ExplorerApi by base {
        val asked = ArrayList<String?>()
        var fails = false
        /** How many of the next requests for an older page are told to slow down. */
        var busyFor = 0
        override suspend fun tokenTransfersPage(address: EvmAddress, cursor: String?): ExplorerPage<ExplorerTokenTransfer> {
            asked += cursor
            if (cursor != null && busyFor > 0) {
                busyFor--
                throw ChainException("429", rateLimited = true)
            }
            if (fails && cursor != null) throw ChainException("offline")
            val index = cursor?.toInt() ?: 0
            return ExplorerPage(pages[index], (index + 1).takeIf { it < pages.size }?.toString())
        }
    }

    private fun page(vararg hashes: String) = hashes.map { incoming(it, 100).copy(timestamp = 1_000 - it.removePrefix("0x").toLong()) }

    private fun TestScope.paged(explorer: ExplorerApi) =
        ActivityRepository(Vault(owner), explorer, ArcNetwork.TESTNET, file, PlainSealer, { clock }, StandardTestDispatcher(testScheduler))

    private fun ActivityRepository.hashes() = state.value.items!!.map { it.hash }

    @Test
    fun olderPagesAreAddedUntilTheFirstPayment() = runTest {
        val repo = paged(PagedExplorer(listOf(page("0x01", "0x02"), page("0x02", "0x03"), page("0x04"))))
        assertEquals(ActivityState.Older.Unknown, repo.state.value.older)
        repo.refresh()
        assertEquals(ActivityState.Older.More, repo.state.value.older)
        repo.loadOlder()
        assertEquals(listOf("0x01", "0x02", "0x03"), repo.hashes())
        repo.loadOlder()
        assertEquals(listOf("0x01", "0x02", "0x03", "0x04"), repo.hashes())
        assertEquals(ActivityState.Older.None, repo.state.value.older)
        repo.loadOlder()
        assertEquals(4, repo.hashes().size)
    }

    @Test
    fun aRefreshKeepsTheOlderPagesUnlessThereIsAGap() = runTest {
        val pages = mutableListOf(page("0x02", "0x03"), page("0x04"))
        val repo = paged(PagedExplorer(pages))
        repo.refresh()
        repo.loadOlder()
        // Something new, and the first page still reaches what is known.
        pages[0] = page("0x01", "0x02")
        repo.refresh(force = true)
        assertEquals(listOf("0x01", "0x02", "0x03", "0x04"), repo.hashes())
        // Nothing in common any more: what lies between is not known, so the list starts over.
        pages[0] = page("0x00")
        repo.refresh(force = true)
        assertEquals(listOf("0x00"), repo.hashes())
        assertEquals(ActivityState.Older.More, repo.state.value.older)
    }

    @Test
    fun aFailedOlderPageKeepsTheListAndCanBeTriedAgain() = runTest {
        val explorer = PagedExplorer(listOf(page("0x01"), page("0x02"))).apply { fails = true }
        val repo = paged(explorer)
        repo.refresh()
        repo.loadOlder()
        assertEquals(ActivityState.Older.Failed, repo.state.value.older)
        assertEquals(listOf("0x01"), repo.hashes())
        assertFalse(repo.loadAll())
        explorer.fails = false
        repo.loadOlder()
        assertEquals(listOf("0x01", "0x02"), repo.hashes())
        assertTrue(repo.loadAll())
    }

    @Test
    fun anExportReadsEveryPage() = runTest {
        val repo = paged(PagedExplorer((1..5).map { page("0x0$it") }))
        assertTrue(repo.loadAll())
        assertEquals(5, repo.hashes().size)
    }

    @Test
    fun anExportWaitsWhenItIsToldToSlowDown() = runTest {
        val explorer = PagedExplorer((1..4).map { page("0x0$it") }).apply { busyFor = 3 }
        val repo = paged(explorer)
        assertTrue(repo.loadAll())
        assertEquals(4, repo.hashes().size)
        // Not for ever, and what was read stays.
        val busy = PagedExplorer(listOf(page("0x01"), page("0x02"))).apply { busyFor = 100 }
        val other = paged(busy)
        assertFalse(other.loadAll())
        assertEquals(ActivityState.Older.Failed, other.state.value.older)
        assertEquals(listOf("0x01"), other.hashes())
    }

    @Test
    fun oneOlderPageSaysAtOnceThatTheExplorerIsBusy() = runTest {
        val explorer = PagedExplorer(listOf(page("0x01"), page("0x02"))).apply { busyFor = 1 }
        val repo = paged(explorer)
        repo.refresh()
        repo.loadOlder()
        assertEquals(ActivityState.Older.Failed, repo.state.value.older)
        assertEquals(2, explorer.asked.size)
    }
}
