package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ApprovalEvent
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ExplorerApi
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
        override suspend fun approvalEvents(owner: EvmAddress) = emptyList<ApprovalEvent>()
        override suspend fun contractName(address: EvmAddress): String? = null
        override suspend fun transactions(address: EvmAddress): List<ExplorerTx> {
            calls++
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
}
