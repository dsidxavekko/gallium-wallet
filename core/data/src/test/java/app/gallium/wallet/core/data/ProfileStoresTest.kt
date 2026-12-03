package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ApprovalEvent
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The encrypted file stores resolve their file and key for the active wallet on every access. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileStoresTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val root: File = Files.createTempDirectory("profiles").toFile()
    private val active = ActiveProfile()
    private val hash = "0x" + "ab".repeat(32)

    /** The same layout as ProfilePaths: real files in "wallet", decoy files in "w2". */
    private fun file(name: String, profile: WalletProfile = active.current) =
        File(root, if (profile == WalletProfile.REAL) "wallet" else "w2").apply { mkdirs() }.let { File(it, name) }

    private val aliases = ArrayList<String>()

    /** Keyed by alias, like two Keystore keys: what one wallet sealed the other can't open. */
    private fun sealer() = object : Sealer {
        private fun mask() = (if (active.isDecoy) 0x33 else 0x5A)

        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor mask()).toByte() }

        override fun open(sealed: ByteArray): ByteArray {
            aliases += if (active.isDecoy) "decoy" else "real"
            return seal(sealed)
        }
    }

    private fun TestScope.dispatcher() = StandardTestDispatcher(testScheduler)

    @Test
    fun contactsOfOneWalletAreNotVisibleInTheOther() = runTest {
        val book = FileContactBook({ file("contacts.enc") }, sealer(), { 1L }, dispatcher(), active.flow)
        advanceUntilIdle()
        book.save("Anna", anna)
        assertEquals(listOf("Anna"), book.contacts.value.map { it.name })

        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        assertEquals(emptyList<Contact>(), book.contacts.value)
        book.save("Mom", mom)
        assertEquals(listOf("Mom"), book.contacts.value.map { it.name })
        assertEquals(null, book.nameOf(anna))

        // A switch changes what is read without a restart.
        active.set(WalletProfile.REAL)
        advanceUntilIdle()
        assertEquals(listOf("Anna"), book.contacts.value.map { it.name })
        assertEquals(null, book.nameOf(mom))
    }

    @Test
    fun theTwoWalletsNeverShareAFile() = runTest {
        val book = FileContactBook({ file("contacts.enc") }, sealer(), { 1L }, dispatcher(), active.flow)
        advanceUntilIdle()
        book.save("Anna", anna)
        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        book.save("Mom", mom)

        val real = file("contacts.enc", WalletProfile.REAL)
        val decoy = file("contacts.enc", WalletProfile.DECOY)
        assertNotEquals(real.absolutePath, decoy.absolutePath)
        assertTrue(real.exists() && decoy.exists())
        // Each file holds only its own wallet's sealed data: the other wallet's key does not open it.
        assertTrue(real.readBytes().isNotEmpty() && !real.readBytes().contentEquals(decoy.readBytes()))
    }

    @Test
    fun notesAreSeparatePerWallet() = runTest {
        val notes = FilePaymentNotes({ file("notes.enc") }, sealer(), dispatcher(), active.flow)
        notes.save(hash, "rent")
        assertEquals(mapOf(hash to "rent"), notes.notes.value)

        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        assertEquals(emptyMap<String, String>(), notes.notes.value)
        notes.save("0x" + "cd".repeat(32), "tea")
        assertEquals(1, notes.notes.value.size)

        active.set(WalletProfile.REAL)
        advanceUntilIdle()
        assertEquals(mapOf(hash to "rent"), notes.notes.value)
    }

    @Test
    fun scheduledTransfersAreSeparatePerWallet() = runTest {
        val store = FileScheduledTransfers({ file("scheduled.enc") }, sealer(), dispatcher(), active.flow)
        val amount = TokenAmount(BigInteger("25000000000000000000"), Asset.USDC.decimals)
        store.add(ScheduledTransfer("a1", 5042002, Asset.USDC, anna, amount, 1_000))

        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        assertEquals(emptyList<ScheduledTransfer>(), store.transfers.value)
        assertEquals(null, store.get("a1"))

        active.set(WalletProfile.REAL)
        advanceUntilIdle()
        assertEquals("a1", store.get("a1")?.id)
    }

    @Test
    fun splitBillsAreSeparatePerWallet() = runTest {
        val store = FileSplitBills({ file("bills.enc") }, sealer(), dispatcher(), active.flow)
        store.awaitLoaded()
        assertEquals(emptyList<SplitBill>(), store.bills.value)
        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        store.awaitLoaded()
        assertEquals(emptyList<SplitBill>(), store.bills.value)
        assertTrue(file("bills.enc", WalletProfile.REAL).absolutePath != file("bills.enc", WalletProfile.DECOY).absolutePath)
    }

    private class Explorer(val hash: String, val owner: EvmAddress, val friend: EvmAddress) : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = emptyList<ApprovalEvent>()
        override suspend fun contractName(address: EvmAddress): String? = null
        override suspend fun transactions(address: EvmAddress) = emptyList<ExplorerTx>()
        override suspend fun tokenTransfers(address: EvmAddress) =
            listOf(ExplorerTokenTransfer(hash, friend, owner, Usdc.ERC20_ADDRESS, "USDC", 6, BigInteger.valueOf(1_500_000), 100))
        override suspend fun tokenHolders(token: EvmAddress): List<app.gallium.wallet.core.chain.TokenHolder> = error("unused")
        override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
    }


    @Test
    fun historyCacheIsSeparatePerWallet() = runTest {
        val repo = ActivityRepository(
            seedVault = seedVault(),
            explorer = Explorer(hash, owner, anna),
            network = ArcNetwork.TESTNET,
            cacheFileOf = { file("history.enc") },
            sealer = sealer(),
            now = { 1_000_000L },
            io = dispatcher(),
            profile = active.flow,
        )
        repo.refresh()
        assertEquals(1, repo.state.value.items!!.size)
        assertTrue(file("history.enc", WalletProfile.REAL).exists())

        active.set(WalletProfile.DECOY)
        advanceUntilIdle()
        // The other wallet's history is gone at once and its cache file is a different one.
        assertEquals(null, repo.state.value.items)
        assertTrue(!file("history.enc", WalletProfile.DECOY).exists())
    }

    private fun seedVault(): SeedVault = ActivityRepositoryTest.Vault(owner)

    @Test
    fun aSwitchWhileSavingNeverWritesIntoTheOtherWalletsFile() = runTest {
        var switchOnSeal = false
        val racing = object : Sealer {
            private val inner = sealer()
            override fun seal(plain: ByteArray): ByteArray {
                // The lock screen opens the other wallet exactly while the data is being sealed.
                if (switchOnSeal) active.set(WalletProfile.DECOY)
                return inner.seal(plain)
            }
            override fun open(sealed: ByteArray) = inner.open(sealed)
        }
        val book = FileContactBook({ file("contacts.enc") }, racing, { 1L }, dispatcher(), active.flow)
        advanceUntilIdle()
        switchOnSeal = true
        val failed = runCatching { book.save("Anna", anna) }.isFailure
        switchOnSeal = false
        advanceUntilIdle()

        assertTrue(failed)
        assertTrue(!file("contacts.enc", WalletProfile.DECOY).exists())
        assertTrue(!file("contacts.enc", WalletProfile.REAL).exists())
        assertEquals(emptyList<Contact>(), book.contacts.value)
    }
}
