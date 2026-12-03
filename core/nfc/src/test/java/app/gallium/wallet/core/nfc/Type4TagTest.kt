package app.gallium.wallet.core.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Type4TagTest {

    private val link = "ethereum:0x9858EfFD232B4033E47d90003D41EC34EcaEda94@5042002?value=1000000000000000000"
    private val ok = byteArrayOf(0x90.toByte(), 0x00)

    private fun hex(text: String) = text.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun Type4Tag.send(text: String) = process(hex(text))

    private val selectApp = "00A4040007 D2760000850101 00"

    @Test
    fun theUriFileHasTheShapeTheNfcForumDescribes() {
        val file = NdefUri.file("ethereum:0xabc")!!
        val text = "ethereum:0xabc"
        // NLEN, then D1 (MB ME SR, well-known), type length 1, payload length, 'U', prefix code 0, the text.
        val expected = hex("0013 D1 01 0F 55 00") + text.toByteArray()
        assertArrayEquals(expected, file)
    }

    @Test
    fun linksThatCannotBeATagAreRefused() {
        assertNull(NdefUri.file(""))
        assertNull(NdefUri.file("x".repeat(NdefUri.MAX_URI_BYTES + 1)))
        assertNull(NdefUri.file("ethereum:0xabc def"))
        assertNull(NdefUri.file("ethereum:é"))
        assertNotNull(NdefUri.file("x".repeat(NdefUri.MAX_URI_BYTES)))
    }

    @Test
    fun aReaderGetsNothingMoreOnceTheOfferIsWithdrawn() {
        var file: ByteArray? = NdefUri.file(link)
        val tag = Type4Tag { file }
        assertArrayEquals(ok, tag.send(selectApp))
        assertArrayEquals(ok, tag.send("00A4000C02 E104"))
        assertEquals(4, tag.send("00B0000002").size) // the first read works

        file = null // the person left the Receive screen
        assertArrayEquals(hex("6A82"), tag.send("00B0000002"))
        assertArrayEquals(hex("6A82"), tag.send("00B0000212"))
    }

    @Test
    fun aReaderCanFollowTheWholeSequenceAndGetTheLink() {
        val file = NdefUri.file(link)!!
        val tag = Type4Tag { file }
        assertArrayEquals(ok, tag.send(selectApp))
        assertArrayEquals(ok, tag.send("00A4000C02 E103"))
        val cc = tag.send("00B000000F")
        assertEquals(17, cc.size)
        assertEquals(0x00, cc[0].toInt())
        assertEquals(0x0F, cc[1].toInt())
        assertArrayEquals(ok, cc.copyOfRange(15, 17))
        assertArrayEquals(ok, tag.send("00A4000C02 E104"))
        // The length first, then the message in pieces of 20 bytes.
        val length = tag.send("00B0000002")
        val nlen = ((length[0].toInt() and 0xFF) shl 8) or (length[1].toInt() and 0xFF)
        assertEquals(file.size - 2, nlen)
        val read = java.io.ByteArrayOutputStream()
        var offset = 2
        while (offset < file.size) {
            val piece = tag.process(byteArrayOf(0x00, 0xB0.toByte(), (offset shr 8).toByte(), offset.toByte(), 20))
            assertArrayEquals(ok, piece.copyOfRange(piece.size - 2, piece.size))
            read.write(piece, 0, piece.size - 2)
            offset += piece.size - 2
        }
        assertArrayEquals(file.copyOfRange(2, file.size), read.toByteArray())
        assertTrue(String(read.toByteArray(), Charsets.US_ASCII).endsWith(link))
    }

    @Test
    fun aWholeReadIsCutAtTheLargestPiece() {
        val file = NdefUri.file("x".repeat(NdefUri.MAX_URI_BYTES))!!
        val tag = Type4Tag { file }
        tag.send(selectApp)
        tag.send("00A4000C02 E104")
        val piece = tag.send("00B0000000") // Le 0 = 256
        assertEquals(Type4Tag.MAX_READ + 2, piece.size)
        val rest = tag.process(byteArrayOf(0x00, 0xB0.toByte(), 0x00, Type4Tag.MAX_READ.toByte(), 0))
        assertEquals(file.size - Type4Tag.MAX_READ + 2, rest.size)
    }

    @Test
    fun nothingOnOfferMeansNoTagAtAll() {
        val tag = Type4Tag { null }
        assertArrayEquals(hex("6A82"), tag.send(selectApp))
        // Without the application nothing else is readable either.
        assertArrayEquals(hex("6A82"), tag.send("00A4000C02 E104"))
        assertArrayEquals(hex("6A82"), tag.send("00B0000002"))
    }

    @Test
    fun otherApplicationsAndFilesAreNotFound() {
        val file = NdefUri.file(link)!!
        val tag = Type4Tag { file }
        assertArrayEquals(hex("6A82"), tag.send("00A4040007 A0000000041010 00")) // a payment card AID
        assertArrayEquals(hex("6A82"), tag.send("00A4000C02 E104")) // no application selected yet
        tag.send(selectApp)
        assertArrayEquals(hex("6A82"), tag.send("00A4000C02 3F00"))
        assertArrayEquals(hex("6A82"), tag.send("00B0000002")) // nothing selected
    }

    @Test
    fun readingPastTheEndAndUnknownCommandsAreRefused() {
        val file = NdefUri.file(link)!!
        val tag = Type4Tag { file }
        tag.send(selectApp)
        tag.send("00A4000C02 E104")
        assertArrayEquals(hex("6B00"), tag.process(byteArrayOf(0x00, 0xB0.toByte(), 0x7F, 0xFF.toByte(), 1)))
        assertArrayEquals(hex("6D00"), tag.send("00D6000002 0000")) // UPDATE BINARY: the tag is read-only
        assertArrayEquals(hex("6D00"), tag.send("80A4040000"))
        assertArrayEquals(hex("6D00"), tag.process(ByteArray(0)))
    }

    @Test
    fun theReaderSeesOneMessageEvenIfTheOfferChangesMidway() {
        var file: ByteArray? = NdefUri.file("ethereum:0xaaaa")
        val tag = Type4Tag { file }
        tag.send(selectApp)
        tag.send("00A4000C02 E104")
        val first = tag.send("00B0000002")
        file = NdefUri.file("ethereum:0xbbbbbbbbbbbbbbbbbbbbbbb")
        val second = tag.send("00B0000002")
        assertArrayEquals(first, second)
    }

    @Test
    fun aNewSessionStartsFromTheBeginning() {
        val file = NdefUri.file(link)!!
        val tag = Type4Tag { file }
        tag.send(selectApp)
        tag.send("00A4000C02 E104")
        tag.reset()
        assertArrayEquals(hex("6A82"), tag.send("00B0000002"))
    }

    @Test
    fun offeringAndWithdrawingIsReflectedForReaders() {
        NfcPayload.withdraw()
        assertNull(NfcPayload.current())
        assertTrue(NfcPayload.offer(link))
        assertNotNull(NfcPayload.current())
        assertTrue(!NfcPayload.offer("not a link"))
        assertNull(NfcPayload.current())
    }
}
