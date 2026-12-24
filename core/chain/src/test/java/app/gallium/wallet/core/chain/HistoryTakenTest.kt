package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryTakenTest {

    private val network = ArcNetwork.TESTNET
    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val friend = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val other = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val eurc = network.tokenOf(Asset.EURC)

    private fun transfer(hash: String, token: EvmAddress, units: Long = 5_000_000, from: EvmAddress = owner, to: EvmAddress = other) =
        ExplorerTokenTransfer(hash, from, to, token, "EURC", 6, BigInteger.valueOf(units), 1_000)

    private fun own(hash: String, input: ByteArray = ByteArray(0), value: Long = 0) = ExplorerTx(
        hash, owner, friend, TokenAmount(BigInteger.valueOf(value), 18), input, TokenAmount.zero(18), false, 1_000, null,
    )

    private fun build(
        transfers: List<ExplorerTokenTransfer>,
        txs: List<ExplorerTx> = emptyList(),
        since: Long = 0,
    ) = HistoryBuilder.build(owner, network, txs, transfers, ownSentSince = since)

    @Test
    fun circleMoneyThatLeftInSomeoneElsesTransactionIsListed() {
        val item = build(listOf(transfer("0x01", eurc))).single()
        val kind = item.kind as Activity.Kind.Taken
        assertEquals(other, kind.to)
        assertEquals(Asset.EURC, kind.money.asset)
        assertNull(item.fee)
    }

    @Test
    fun unknownTokensAndZeroAmountsAreNeverCalledTaken() {
        val transfers = listOf(transfer("0x01", other), transfer("0x02", eurc, units = 0))
        assertEquals(emptyList<Activity>(), build(transfers))
    }

    @Test
    fun theWalletsOwnPaymentIsNotTaken() {
        assertEquals(1, build(listOf(transfer("0x01", eurc)), listOf(own("0x01"))).count { it.kind is Activity.Kind.Sent })
        assertEquals(0, build(listOf(transfer("0x01", eurc)), listOf(own("0x01"))).count { it.kind is Activity.Kind.Taken })
    }

    @Test
    fun nothingIsSaidAboutTransfersOlderThanTheWalletsListedTransactions() {
        assertEquals(emptyList<Activity>(), build(listOf(transfer("0x01", eurc)), since = 1_000))
    }

    @Test
    fun aContractCallShowsTheUsdcItCarriedAndADeploymentIsListedWithItsFee() {
        val fee = TokenAmount(BigInteger.TEN, 18)
        val call = own("0x01", byteArrayOf(1, 2, 3, 4), value = 5).copy(fee = fee)
        val deploy = own("0x02", byteArrayOf(0x60, 0x60)).copy(to = null, fee = fee, createdContract = other)
        val failed = own("0x03", byteArrayOf(0x60, 0x60)).copy(to = null, fee = fee, failed = true)
        val items = build(emptyList(), listOf(call, deploy, failed))

        assertEquals(BigInteger.valueOf(5), (items[0].kind as Activity.Kind.Called).money!!.amount!!.units)
        assertEquals(Activity.Kind.Created(other), items[1].kind)
        assertEquals(Activity.Kind.Created(Activity.NO_CONTRACT), items[2].kind)
        assertEquals(listOf(fee, fee, fee), items.map { it.fee })
        assertEquals(items, ActivityCodec.decode(ActivityCodec.encode(items, emptyMap()), network).first)
    }

    @Test
    fun aCachedCallFromBeforeAmountsWereKeptStillReads() {
        val old = """{"v":1,"items":[{"hash":"0x01","time":1,"failed":false,"k":"called","who":"${friend.checksummed}"}],"names":{}}"""
        assertEquals(Activity.Kind.Called(friend), ActivityCodec.decode(old, network).first.single().kind)
    }

    @Test
    fun entriesOfOneTransactionHaveTheirOwnIds() {
        val transfers = listOf(transfer("0x01", eurc), transfer("0x01", eurc, units = 7))
        val items = build(transfers)
        assertEquals(listOf("0x01", "0x01-1"), items.map { it.id })
        val cached = ActivityCodec.decode(ActivityCodec.encode(items, emptyMap()), network).first
        assertEquals(items, cached)
    }

    @Test
    fun recipientsAndNotesSurviveTheCacheAndAnOlderFileHasNone() {
        val note = Hex.encode(byteArrayOf(0x47, 0x4e, 0x01) + ByteArray(125))
        val text = ActivityCodec.encode(emptyList(), emptyMap(), listOf(friend, other), mapOf("0x01" to note))
        assertEquals(listOf(friend, other), ActivityCodec.decodeRecipients(text))
        assertEquals(mapOf("0x01" to note), ActivityCodec.decodeNotes(text))
        val old = """{"v":1,"items":[],"names":{}}"""
        assertEquals(emptyList<EvmAddress>(), ActivityCodec.decodeRecipients(old))
        assertEquals(emptyMap<String, String>(), ActivityCodec.decodeNotes(old))
    }

    @Test
    fun callDataThatOnlyBeginsLikeANoteIsAContractCall() {
        val header = byteArrayOf(0x47, 0x4e, 0x01)
        val almost = header + ByteArray(130)
        assertEquals(friend, (build(emptyList(), listOf(own("0x01", almost, value = 5))).single().kind as Activity.Kind.Called).contract)
        val whole = header + ByteArray(125)
        assertEquals(Activity.Kind.Called(friend), build(emptyList(), listOf(own("0x01", whole))).single().kind)
        assertEquals(Activity.Kind.Sent::class, build(emptyList(), listOf(own("0x01", whole, value = 5))).single().kind::class)
    }
}
