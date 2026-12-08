package app.gallium.wallet.core.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PaymentNotesTest {
    private val dir: File = Files.createTempDirectory("notes").toFile()
    private val file = File(dir, "notes.enc")

    private object XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private fun TestScope.store() = FilePaymentNotes(file, XorSealer, StandardTestDispatcher(testScheduler))
    private fun hash(n: Int) = "0x" + n.toString(16).padStart(64, '0')

    @Test
    fun savedNotesComeBackAfterARestart() = runTest {
        val a = store()
        a.save(hash(1), "Pizza 🍕")
        a.save(hash(2), "Дякую!")
        advanceUntilIdle()
        val b = store()
        b.awaitLoaded()
        advanceUntilIdle()
        assertEquals(mapOf(hash(1) to "Pizza 🍕", hash(2) to "Дякую!"), b.notes.value)
    }

    @Test
    fun theFileIsNotPlainText() = runTest {
        store().save(hash(1), "very private")
        advanceUntilIdle()
        assertFalse(file.readBytes().decodeToString().contains("very private"))
    }

    @Test
    fun hashCaseDoesNotMatter() = runTest {
        val s = store()
        s.save("0x" + "AB".repeat(32), "x")
        advanceUntilIdle()
        assertTrue(("0x" + "ab".repeat(32)) in s.notes.value)
    }

    @Test
    fun theOldestGoWhenThereAreTooMany() = runTest {
        val s = store()
        repeat(PaymentNotes.MAX_NOTES + 3) { s.save(hash(it), "n$it") }
        advanceUntilIdle()
        assertEquals(PaymentNotes.MAX_NOTES, s.notes.value.size)
        assertFalse(hash(0) in s.notes.value)
        assertTrue(hash(PaymentNotes.MAX_NOTES + 2) in s.notes.value)
    }

    @Test
    fun aFileWithMoreNotesThanAreWrittenKeepsOnlyTheNewest() {
        val text = (1..PaymentNotes.MAX_NOTES + 20).joinToString("\n") { "${hash(it)} SGk" }
        val decoded = PaymentNoteCodec.decode(text.encodeToByteArray())
        assertEquals(PaymentNotes.MAX_NOTES, decoded.size)
        assertEquals(hash(21), decoded.keys.first())
        assertEquals(hash(PaymentNotes.MAX_NOTES + 20), decoded.keys.last())
    }

    @Test
    fun aDamagedLineIsSkippedNotTheWholeFile() {
        val good = hash(5)
        val text = "garbage\n$good SGk\n0xnothash SGk\n${hash(6)} !!!!"
        val decoded = PaymentNoteCodec.decode(text.encodeToByteArray())
        assertEquals(mapOf(good to "Hi"), decoded)
    }
}
