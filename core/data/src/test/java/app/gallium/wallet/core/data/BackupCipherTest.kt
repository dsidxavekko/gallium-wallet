package app.gallium.wallet.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCipherTest {

    private val phrase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        .toByteArray()
    private val password = "correct horse battery staple".toCharArray()

    // Few iterations keep the tests fast; the format reads the count from the file.
    private fun seal(p: ByteArray = phrase, pw: CharArray = password) =
        BackupCipher.seal(p, pw, iterations = 1000)

    private fun open(file: ByteArray, pw: CharArray = password) =
        BackupCipher.open(file, pw)

    @Test
    fun roundTrip() {
        val result = open(seal())
        assertTrue(result is BackupCipher.Opened.Phrase)
        assertArrayEquals(phrase, (result as BackupCipher.Opened.Phrase).bytes)
    }

    @Test
    fun twentyFourWordsFit() {
        val long = List(24) { "abandon" }.joinToString(" ").toByteArray()
        val result = open(seal(long)) as BackupCipher.Opened.Phrase
        assertArrayEquals(long, result.bytes)
    }

    @Test
    fun wrongPasswordIsReportedAsSuch() {
        assertEquals(BackupCipher.Opened.WrongPassword, open(seal(), "another password here".toCharArray()))
    }

    @Test
    fun fileSizeDoesNotDependOnPhraseLength() {
        val short = seal("abandon".toByteArray())
        assertEquals(short.size, seal(phrase).size)
    }

    @Test
    fun sameInputGivesDifferentFiles() {
        assertNotEquals(seal().toList(), seal().toList())
    }

    @Test
    fun fileDoesNotContainThePhrase() {
        val text = String(seal(), Charsets.ISO_8859_1)
        assertFalse(text.contains("abandon"))
    }

    @Test
    fun everyFlippedByteIsRejected() {
        val file = seal()
        for (i in file.indices) {
            val copy = file.copyOf()
            copy[i] = (copy[i].toInt() xor 1).toByte()
            val result = open(copy)
            assertFalse("byte $i was accepted", result is BackupCipher.Opened.Phrase)
        }
    }

    @Test
    fun truncatedAndEmptyFilesAreDamaged() {
        val file = seal()
        assertEquals(BackupCipher.Opened.Damaged, open(ByteArray(0)))
        assertEquals(BackupCipher.Opened.Damaged, open(file.copyOf(10)))
        assertEquals(BackupCipher.Opened.Damaged, open(file.copyOf(file.size - 1)))
    }

    @Test
    fun hugeFileIsRejectedWithoutWork() {
        assertEquals(BackupCipher.Opened.Damaged, open(ByteArray(1_000_000)))
    }

    @Test
    fun absurdIterationCountIsRejectedBeforeDeriving() {
        val file = seal()
        // Slot layout: magic(3) version(1) count(1) type(1) length(2), then iterations as a big-endian int.
        val at = 3 + 1 + 1 + 1 + 2
        file[at] = 0x7f
        assertEquals(BackupCipher.Opened.Damaged, open(file))
    }

    @Test
    fun obviousPasswordsAreRefused() {
        assertFalse(BackupCipher.isStrongEnough("123456789012".toCharArray()))
        assertFalse(BackupCipher.isStrongEnough("aaaaaaaaaaaa".toCharArray()))
        assertFalse(BackupCipher.isStrongEnough("abababababab".toCharArray()))
        assertTrue(BackupCipher.isStrongEnough("correct horse battery".toCharArray()))
    }

    @Test
    fun shortPasswordIsRefused() {
        assertFalse(BackupCipher.isStrongEnough("short".toCharArray()))
        assertTrue(BackupCipher.isStrongEnough(password))
    }

    // The same password typed on two keyboards: "é" as one code point, or as "e" and a combining accent.
    private val composedPassword = "caf\u00e9 horse battery".toCharArray()
    private val decomposedPassword = "cafe\u0301 horse battery".toCharArray()

    @Test
    fun aPasswordComposedDifferentlyStillOpensTheBackup() {
        assertTrue(open(seal(pw = decomposedPassword), composedPassword) is BackupCipher.Opened.Phrase)
        assertTrue(open(seal(pw = composedPassword), decomposedPassword) is BackupCipher.Opened.Phrase)
    }

    @Test
    fun anOlderFileSealedWithTheRawFormStillOpens() {
        val old = BackupCipher.sealExactly(phrase, decomposedPassword, iterations = 1000)
        assertTrue(open(old, decomposedPassword) is BackupCipher.Opened.Phrase)
    }

    @Test
    fun theLengthIsCountedAfterComposing() {
        // Twelve chars as typed, eleven once composed.
        assertFalse(BackupCipher.isLongEnough("cafe\u0301 horse!".toCharArray()))
    }
}
