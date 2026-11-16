package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryNoteTest {
    private val network = ArcNetwork.TESTNET
    private val me = EvmAddress.fromAnyCase("0x" + "11".repeat(20))
    private val friend = EvmAddress.fromAnyCase("0x" + "22".repeat(20))
    private val note = NoteCipher.encrypt("Pizza", ByteArray(33).also { it[0] = 2 }.let { _ ->
        // any valid public key: the generator point
        "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    })

    private fun usdc(cents: Long) = TokenAmount(java.math.BigInteger.valueOf(cents).multiply(java.math.BigInteger.TEN.pow(16)), 18)

    private fun tx(hash: String, from: EvmAddress, to: EvmAddress, input: ByteArray) =
        ExplorerTx(hash, from, to, usdc(100), input, usdc(0), false, 1_700_000_000, null)

    @Test
    fun aSentTransferWithANoteIsStillASend() {
        val h = "0x" + "aa".repeat(32)
        val history = HistoryBuilder.build(me, network, listOf(tx(h, me, friend, note)), emptyList())
        val item = history.single()
        assertTrue(item.kind is Activity.Kind.Sent)
        assertEquals(Asset.USDC, (item.kind as Activity.Kind.Sent).money.asset)
        assertNotNull(item.note)
    }

    @Test
    fun aReceivedTransferCarriesTheNoteOfItsTransaction() {
        val h = "0x" + "bb".repeat(32)
        val transfer = ExplorerTokenTransfer(h, friend, me, Usdc.ERC20_ADDRESS, "USDC", 6, java.math.BigInteger("1000000"), 1_700_000_000)
        val history = HistoryBuilder.build(me, network, listOf(tx(h, friend, me, note)), listOf(transfer))
        val item = history.single()
        assertTrue(item.kind is Activity.Kind.Received)
        assertEquals(Hex.encode(note), item.note)
    }

    @Test
    fun otherCallDataIsNotANote() {
        val h = "0x" + "cc".repeat(32)
        val history = HistoryBuilder.build(me, network, listOf(tx(h, me, friend, byteArrayOf(1, 2, 3, 4, 5))), emptyList())
        assertTrue(history.single().kind is Activity.Kind.Called)
        assertNull(history.single().note)
    }

    @Test
    fun theCacheKeepsAndChecksTheNote() {
        val h = "0x" + "aa".repeat(32)
        val items = HistoryBuilder.build(me, network, listOf(tx(h, me, friend, note)), emptyList())
        val back = ActivityCodec.decode(ActivityCodec.encode(items, emptyMap()), network).first
        assertEquals(items.single().note, back.single().note)
        val damaged = ActivityCodec.encode(items, emptyMap()).replace(Hex.encode(note).drop(2).take(6), "zzzzzz")
        assertNull(ActivityCodec.decode(damaged, network).first.single().note)
    }

    @Test
    fun aNoteIsNotAnUnknownCall() {
        val effects = CallDecoder.decode(friend, usdc(100), note)
        assertEquals(1, effects.size)
        assertTrue(effects.single() is TxEffect.SendsUsdc)
    }

    private val eurc = network.eurc

    @Test
    fun aTokenTransferCarriesItsNoteAfterTheCall() {
        val call = Erc20.transfer(friend, java.math.BigInteger("2500000"))
        assertEquals(Hex.encode(note), Hex.encode(PaymentNote.inCallData(call + note)!!))
        assertNull(PaymentNote.inCallData(call))
        assertNull(PaymentNote.inCallData(call + byteArrayOf(1, 2, 3)))
        // another call with the same tail is not a transfer carrying a note
        assertNull(PaymentNote.inCallData(Erc20.balanceOf(friend) + ByteArray(32) + note))
        assertEquals(Hex.encode(note), Hex.encode(PaymentNote.inCallData(note)!!))
    }

    @Test
    fun aSentTokenTransferWithANoteIsStillASendOfThatToken() {
        val h = "0x" + "dd".repeat(32)
        val input = Erc20.transfer(friend, java.math.BigInteger("2500000")) + note
        val sentTx = ExplorerTx(h, me, eurc, TokenAmount.zero(18), input, usdc(0), false, 1_700_000_000, null)
        val item = HistoryBuilder.build(me, network, listOf(sentTx), emptyList()).single()
        val kind = item.kind as Activity.Kind.Sent
        assertEquals(Asset.EURC, kind.money.asset)
        assertEquals(friend, kind.to)
        assertEquals(Hex.encode(note), item.note)
    }

    @Test
    fun theDecoderStillReadsATransferWithANoteBehindIt() {
        val effects = CallDecoder.decode(eurc, TokenAmount.zero(18), Erc20.transfer(friend, java.math.BigInteger("2500000")) + note)
        val effect = effects.single() as TxEffect.SendsToken
        assertEquals(friend, effect.to)
        assertEquals(java.math.BigInteger("2500000"), effect.amount)
    }
}
