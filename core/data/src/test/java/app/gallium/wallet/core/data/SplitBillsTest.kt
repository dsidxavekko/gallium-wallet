package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ExplorerPage
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SplitBillsTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val stranger = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val fakeEurc = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val eurcToken = EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a")
    private val file = File(Files.createTempDirectory("bills").toFile(), "bills.enc")

    private object XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private fun TestScope.store() = FileSplitBills(file, XorSealer, StandardTestDispatcher(testScheduler))

    private fun usd(text: String) = Asset.USDC.parse(text)!!
    private fun eur(text: String) = Asset.EURC.parse(text)!!
    private fun hash(n: Int) = "0x" + n.toString(16).padStart(64, '0')

    /** $30 between Anna and Bob, made at second 1000. */
    private fun bill(id: String = "b1", createdAt: Long = 1_000_000, each: String = "10", chainId: Long = TESTNET) = SplitBill(
        id = id,
        chainId = chainId,
        asset = Asset.USDC,
        total = usd("30"),
        createdAt = createdAt,
        shares = listOf(BillShare(anna, "Anna", usd(each)), BillShare(bob, "Bob", usd(each))),
    )

    /** Incoming dollars the way history reports them: 6 decimals, from the Transfer event. */
    private fun received(n: Int, from: EvmAddress, dollars: String, at: Long = 2_000, failed: Boolean = false) = Activity(
        hash = hash(n),
        timestamp = at,
        kind = Activity.Kind.Received(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount.parse(dollars, 6)), from),
        failed = failed,
    )

    private fun paid(bills: List<SplitBill>, id: String = "b1") = bills.first { it.id == id }.shares.map { it.paid }

    // --- Settlement ---

    @Test
    fun aPaymentCountedForADeletedBillPaysNoOtherBill() = runTest {
        val store = store()
        val history = listOf(received(1, anna, "10"))
        store.add(bill())
        store.update { BillSettlement.settle(it, history, TESTNET, store.spent) }
        store.remove("b1")
        store.add(bill("b2"))

        // Read back by a new process: what was spent is in the file.
        val reopened = store()
        reopened.update { BillSettlement.settle(it, history, TESTNET, reopened.spent) }

        assertEquals(setOf(hash(1)), reopened.spent)
        assertEquals(listOf(null, null), paid(reopened.bills.value, "b2"))
    }

    @Test
    fun aMatchThePersonUndidIsNotMadeAgain() = runTest {
        val store = store()
        val history = listOf(received(1, anna, "10"))
        store.add(bill())
        store.update { BillSettlement.settle(it, history, TESTNET, store.spent) }

        store.markPaid("b1", anna, paid = false)
        store.update { BillSettlement.settle(it, history, TESTNET, store.spent) }

        assertEquals(listOf(null, null), paid(store.bills.value))
    }

    @Test
    fun onlyTheNewestSpentPaymentsAreKept() {
        val many = (1..SplitBillCodec.MAX_SPENT + 3).map(::hash)
        val read = SplitBillCodec.decodeSpent(SplitBillCodec.encode(listOf(bill()), many))
        assertEquals(many.takeLast(SplitBillCodec.MAX_SPENT), read)
        assertEquals(emptyList<String>(), SplitBillCodec.decodeSpent(SplitBillCodec.encode(listOf(bill()))))
    }

    @Test
    fun aCheckThatCannotSaveDoesNotFail() = runTest {
        val failing = object : SplitBills {
            override val bills: StateFlow<List<SplitBill>> = MutableStateFlow(listOf(bill()))
            override suspend fun awaitLoaded() = Unit
            override suspend fun update(change: (List<SplitBill>) -> List<SplitBill>) = throw IOException("disk full")
        }
        val explorer = object : ExplorerApi by UnavailableExplorerApi {
            override suspend fun transactions(address: EvmAddress) = emptyList<ExplorerTx>()
            override suspend fun tokenTransfers(address: EvmAddress) = emptyList<ExplorerTokenTransfer>()
            override suspend fun transactionsPage(address: EvmAddress, sentOnly: Boolean, cursor: String?) = ExplorerPage(transactions(address), next = null)
            override suspend fun tokenTransfersPage(address: EvmAddress, cursor: String?) = ExplorerPage(tokenTransfers(address), next = null)
            override suspend fun contractName(address: EvmAddress): String? = null
        }
        val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = true)
        val history = ActivityRepository(
            ActivityRepositoryTest.Vault(stranger), explorer, network,
            File(file.parentFile, "history.enc"), XorSealer, { 1_000_000L }, StandardTestDispatcher(testScheduler),
        )

        SplitBillChecker(failing, history, network).check()

        assertEquals(emptyList<Activity>(), history.state.value.items)
    }

    @Test
    fun anExactPaymentFromTheFriendSettlesTheirShare() {
        val after = BillSettlement.settle(listOf(bill()), listOf(received(1, anna, "10")), TESTNET)
        assertEquals(listOf(SharePaid.Transfer(hash(1)), null), paid(after))
        assertEquals(1, after.single().paidCount)
        assertFalse(after.single().settled)
    }

    @Test
    fun everyoneWhoPaidIsTickedOff() {
        val after = BillSettlement.settle(listOf(bill()), listOf(received(2, bob, "10"), received(1, anna, "10")), TESTNET)
        assertTrue(after.single().settled)
    }

    @Test
    fun anotherAmountIsNotThisShare() {
        val history = listOf(received(1, anna, "9.99"), received(2, anna, "10.000001"), received(3, anna, "25"))
        assertEquals(listOf(null, null), paid(BillSettlement.settle(listOf(bill()), history, TESTNET)))
    }

    @Test
    fun aStrangerPayingTheSameAmountDoesNotCount() {
        assertEquals(listOf(null, null), paid(BillSettlement.settle(listOf(bill()), listOf(received(1, stranger, "10")), TESTNET)))
    }

    @Test
    fun moneyFromBeforeTheBillDoesNotCount() {
        val old = received(1, anna, "10", at = 1_000 - BillSettlement.CLOCK_SLACK_SECONDS - 1)
        assertEquals(listOf(null, null), paid(BillSettlement.settle(listOf(bill()), listOf(old), TESTNET)))
        // A slightly slow phone clock is forgiven.
        val justBefore = received(2, anna, "10", at = 1_000 - BillSettlement.CLOCK_SLACK_SECONDS)
        assertEquals(SharePaid.Transfer(hash(2)), paid(BillSettlement.settle(listOf(bill()), listOf(justBefore), TESTNET))[0])
    }

    @Test
    fun failedTransfersAndOtherKindsOfActivityDoNotCount() {
        val sent = Activity(hash(5), 2_000, Activity.Kind.Sent(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", usd("10")), anna))
        val history = listOf(received(1, anna, "10", failed = true), sent)
        assertEquals(listOf(null, null), paid(BillSettlement.settle(listOf(bill()), history, TESTNET)))
    }

    @Test
    fun aTokenThatOnlyLooksLikeTheAssetDoesNotCount() {
        val eurBill = bill().copy(asset = Asset.EURC, total = eur("30"), shares = listOf(BillShare(anna, "Anna", eur("10"))))
        val fake = Activity(hash(1), 2_000, Activity.Kind.Received(Money(fakeEurc, null, "EURC", eur("10")), anna))
        assertEquals(listOf(null), paid(BillSettlement.settle(listOf(eurBill), listOf(fake), TESTNET)))
        // Dollars don't pay a euro bill either.
        assertEquals(listOf(null), paid(BillSettlement.settle(listOf(eurBill), listOf(received(2, anna, "10")), TESTNET)))
        val real = Activity(hash(3), 2_000, Activity.Kind.Received(Money(eurcToken, Asset.EURC, "EURC", eur("10")), anna))
        assertEquals(listOf(SharePaid.Transfer(hash(3))), paid(BillSettlement.settle(listOf(eurBill), listOf(real), TESTNET)))
    }

    @Test
    fun onePaymentSettlesOnlyOneShareOldestBillFirst() {
        val older = bill("old", createdAt = 1_000_000)
        val newer = bill("new", createdAt = 1_500_000)
        val one = BillSettlement.settle(listOf(newer, older), listOf(received(1, anna, "10")), TESTNET)
        assertEquals(SharePaid.Transfer(hash(1)), paid(one, "old")[0])
        assertNull(paid(one, "new")[0])
        // The second payment goes to the second bill, and the order of the list is kept.
        val two = BillSettlement.settle(one, listOf(received(1, anna, "10"), received(2, anna, "10")), TESTNET)
        assertEquals(SharePaid.Transfer(hash(2)), paid(two, "new")[0])
        assertEquals(listOf("new", "old"), two.map { it.id })
    }

    @Test
    fun aShareTickedByHandIsLeftAloneAndThePaymentIsFreeForAnotherBill() {
        val ticked = bill("old").let { b -> b.copy(shares = b.shares.map { if (it.person == anna) it.copy(paid = SharePaid.ByHand) else it }) }
        val after = BillSettlement.settle(listOf(ticked, bill("new", createdAt = 1_500_000)), listOf(received(1, anna, "10")), TESTNET)
        assertEquals(SharePaid.ByHand, paid(after, "old")[0])
        assertEquals(SharePaid.Transfer(hash(1)), paid(after, "new")[0])
    }

    @Test
    fun billsOfAnotherNetworkAreLeftAlone() {
        val mainnet = bill(chainId = 5042)
        assertEquals(listOf(null, null), paid(BillSettlement.settle(listOf(mainnet), listOf(received(1, anna, "10")), TESTNET)))
    }

    @Test
    fun nothingNewReturnsTheSameList() {
        val bills = listOf(bill())
        assertSame(bills, BillSettlement.settle(bills, emptyList(), TESTNET))
    }

    // --- Store ---

    @Test
    fun savesAndReadsBackNewestFirst() = runTest {
        val store = store()
        store.add(bill("a", createdAt = 1_000))
        store.add(bill("b", createdAt = 2_000))
        advanceUntilIdle()
        assertEquals(listOf("b", "a"), store.bills.value.map { it.id })
        val reopened = store()
        reopened.awaitLoaded()
        assertEquals(store.bills.value, reopened.bills.value)
    }

    @Test
    fun ticksAndUnticksAShareByHand() = runTest {
        val store = store()
        store.add(bill())
        store.markPaid("b1", bob, paid = true)
        assertEquals(listOf(null, SharePaid.ByHand), paid(store.bills.value))
        store.markPaid("b1", bob, paid = false)
        assertEquals(listOf(null, null), paid(store.bills.value))
        // Unknown bill or person: nothing changes.
        store.markPaid("nope", bob, paid = true)
        store.markPaid("b1", stranger, paid = true)
        assertEquals(listOf(bill()), store.bills.value)
    }

    @Test
    fun removesOnlyThatBill() = runTest {
        val store = store()
        store.add(bill("a"))
        store.add(bill("b"))
        store.remove("a")
        assertEquals(listOf("b"), store.bills.value.map { it.id })
    }

    @Test
    fun pastTheCapTheOldestSettledBillGoesFirst() = runTest {
        val store = store()
        val settledOld = bill("old-paid", createdAt = 1).let { b -> b.copy(shares = b.shares.map { it.copy(paid = SharePaid.ByHand) }) }
        store.add(bill("old-open", createdAt = 0))
        store.add(settledOld)
        repeat(SplitBillCodec.MAX_BILLS - 2) { store.add(bill("b$it", createdAt = 10L + it)) }
        store.add(bill("newest", createdAt = 1_000))
        assertEquals(SplitBillCodec.MAX_BILLS, store.bills.value.size)
        val reopened = store()
        reopened.awaitLoaded()
        val ids = reopened.bills.value.map { it.id }
        assertEquals(SplitBillCodec.MAX_BILLS, ids.size)
        assertTrue("newest" in ids && "old-open" in ids)
        assertFalse("old-paid" in ids)
    }

    @Test
    fun whenNoBillIsSettledANewOneIsRefusedNotLostLater() = runTest {
        val store = store()
        repeat(SplitBillCodec.MAX_BILLS) { store.add(bill("b$it", createdAt = it.toLong())) }
        assertTrue(runCatching { store.add(bill("one-more", createdAt = 1_000)) }.isFailure)
        val reopened = store()
        reopened.awaitLoaded()
        assertEquals(SplitBillCodec.MAX_BILLS, reopened.bills.value.size)
        assertFalse(reopened.bills.value.any { it.id == "one-more" })
    }

    @Test
    fun tooManyPeopleOnOneBillIsRefused() {
        val many = bill().copy(shares = List(SplitBillCodec.MAX_SHARES + 1) { BillShare(EvmAddress.fromAnyCase("0x" + (it + 1).toString(16).padStart(40, '0')), "P$it", usd("1")) })
        assertTrue(runCatching { SplitBillCodec.fit(listOf(many)) }.isFailure)
    }

    @Test
    fun nothingIsStoredAsPlainText() = runTest {
        store().add(bill())
        advanceUntilIdle()
        assertFalse(file.readBytes().decodeToString().contains(anna.checksummed))
    }

    @Test
    fun aDamagedFileGivesAnEmptyListAndStillWorks() = runTest {
        file.writeBytes(byteArrayOf(1, 2, 3))
        val store = store()
        store.awaitLoaded()
        assertEquals(emptyList<SplitBill>(), store.bills.value)
        store.add(bill())
        assertEquals(1, store.bills.value.size)
    }

    // --- Codec ---

    @Test
    fun codecRoundTrips() {
        val euros = SplitBill(
            "e-1", 5042, Asset.EURC, eur("12.5"), 5,
            listOf(BillShare(anna, "Anna Maria 🍕", eur("6.25"), SharePaid.Transfer(hash(255))), BillShare(bob, "Bob", eur("6.25"), SharePaid.ByHand)),
        )
        val all = listOf(bill(), euros)
        assertEquals(all, SplitBillCodec.decode(SplitBillCodec.encode(all)))
    }

    @Test
    fun codecSkipsWhatItCannotReadAndKeepsTheRest() {
        val good = bill()
        val goodText = SplitBillCodec.encode(listOf(good)).decodeToString().trimEnd()
        val name = "QW5uYQ"
        val text = listOf(
            // A share with no bill before it.
            "S ${anna.checksummed} $name 5 -",
            goodText,
            // Broken shares of the good bill: bad address, zero, negative, bad name, bad status, the same person twice.
            "S 0xnope $name 5 -",
            "S ${stranger.checksummed} $name 0 -",
            "S ${stranger.checksummed} $name -5 -",
            "S ${stranger.checksummed} !!! 5 -",
            "S ${stranger.checksummed} $name 5 maybe",
            "S ${anna.checksummed} $name 5 -",
            // Bad bills, each with a share that must not be glued to the good bill.
            "B bad/id USDC 1 5042002 5", "S ${stranger.checksummed} $name 5 -",
            "B x BTC 1 5042002 5", "S ${stranger.checksummed} $name 5 -",
            "B y USDC ${BigInteger.ONE.shiftLeft(256)} 5042002 5", "S ${stranger.checksummed} $name 5 -",
            "B z USDC 1 0 5", "S ${stranger.checksummed} $name 5 -",
            "garbage", "S ${stranger.checksummed} $name 5 -",
            // A bill nobody was asked to pay.
            "B empty USDC 1 5042002 5",
        ).joinToString("\n")
        assertEquals(listOf(good), SplitBillCodec.decode(text.encodeToByteArray()))
    }

    private companion object {
        const val TESTNET = 5042002L
    }
}
