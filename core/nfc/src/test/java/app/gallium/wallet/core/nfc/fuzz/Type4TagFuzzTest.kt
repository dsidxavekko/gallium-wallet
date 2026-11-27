package app.gallium.wallet.core.nfc.fuzz

import app.gallium.wallet.core.fuzz.Fuzz
import app.gallium.wallet.core.nfc.NdefUri
import app.gallium.wallet.core.nfc.Type4Tag
import org.junit.Assert.assertTrue
import org.junit.Test

class Type4TagFuzzTest {

    private val file = NdefUri.file("ethereum:0x9858EfFD232B4033E47d90003D41EC34EcaEda94@5042?value=1")

    @Test
    fun anyBytesFromAReaderGetAnAnswerWithoutCrashing() = Fuzz.run("nfc-type4-random") { random ->
        val tag = Type4Tag { file }
        repeat(6) {
            val answer = tag.process(Fuzz.bytes(random, 300))
            assertTrue(answer.size >= 2)
        }
    }

    @Test
    fun almostRightCommandsGetAnAnswerWithoutCrashing() = Fuzz.run("nfc-type4-near-valid") { random ->
        val tag = Type4Tag { if (random.nextInt(8) == 0) null else file }
        val select = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x07, 0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00)
        val commands = listOf(select, byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x04), byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x10))
        repeat(8) {
            val command = commands[random.nextInt(commands.size)].copyOf()
            if (random.nextBoolean()) command[random.nextInt(command.size)] = random.nextInt().toByte()
            val shortened = if (random.nextInt(4) == 0) command.copyOf(random.nextInt(command.size + 1)) else command
            val answer = tag.process(shortened)
            assertTrue(answer.size >= 2 && answer.size <= Type4Tag.MAX_READ + 2)
        }
    }

    @Test
    fun anyTextIsEitherAValidTagFileOrRefused() = Fuzz.run("nfc-ndef-uri") { random ->
        val text = Fuzz.text(random, 300)
        val result = NdefUri.file(text)
        if (result != null) {
            val nlen = ((result[0].toInt() and 0xFF) shl 8) or (result[1].toInt() and 0xFF)
            assertTrue(nlen == result.size - 2 && result.size <= 512)
        }
    }
}
