package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactBookTest {

    @Test
    fun refusesNamesThatHideBehindInvisibleOrLookAlikeCharacters() = runTest {
        val book = book()
        assertEquals(SaveContact.BadName, book.save("An\u202Ena", anna))
        assertEquals(SaveContact.BadName, book.save("An\u200Bna", anna))
        assertEquals(SaveContact.Saved, book.save("Anna", anna))
        // Cyrillic "А" looks exactly like Latin "A".
        assertEquals(SaveContact.NameTaken(anna), book.save("\u0410nna", mom))
        // Names in other alphabets stay apart.
        assertEquals(SaveContact.Saved, book.save("\u041C\u0430\u043C\u0430", mom))
        assertEquals(SaveContact.Saved, book.save("\u041C\u0430\u0448\u0430", EvmAddress("0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC")))
    }

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val dir: File = Files.createTempDirectory("contacts").toFile()
    private val file = File(dir, "contacts.enc")
    private var clock = 1_000L

    /** Reversible, and makes sure nothing is stored as plain text. */
    private object XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private fun TestScope.book() = FileContactBook(file, XorSealer, { clock }, StandardTestDispatcher(testScheduler)).also { advanceUntilIdle() }

    @Test
    fun savesRenamesAndRemoves() = runTest {
        val book = book()
        assertEquals(SaveContact.Saved, book.save("  Anna   K ", anna))
        assertEquals("Anna K", book.nameOf(anna))
        assertEquals(SaveContact.Saved, book.save("Anna", anna))
        assertEquals(listOf(Contact("Anna", anna)), book.contacts.value)
        book.remove(anna)
        assertNull(book.nameOf(anna))
    }

    /** A sealer whose Keystore key is briefly unavailable. */
    private class FlakySealer(var broken: Boolean) : Sealer {
        override fun seal(plain: ByteArray) = XorSealer.seal(plain)
        override fun open(sealed: ByteArray): ByteArray = if (broken) throw java.security.GeneralSecurityException("Keystore busy") else XorSealer.open(sealed)
    }

    @Test
    fun aFileThatCantBeReadIsNotOverwritten() = runTest {
        book().save("Anna", anna)
        val sealer = FlakySealer(broken = true)
        val book = FileContactBook(file, sealer, { clock }, StandardTestDispatcher(testScheduler)).also { advanceUntilIdle() }
        assertEquals(emptyList<Contact>(), book.contacts.value)

        // Writing now would replace Anna with just Mom: refused.
        val refused = try {
            book.save("Mom", mom)
            false
        } catch (_: java.io.IOException) {
            true
        }
        assertTrue(refused)
        // Once the file opens again, the change goes on top of what was there.
        sealer.broken = false
        assertEquals(SaveContact.Saved, book.save("Mom", mom))
        assertEquals(setOf("Anna", "Mom"), book.contacts.value.map { it.name }.toSet())
    }

    @Test
    fun refusesBadAndDuplicateNames() = runTest {
        val book = book()
        assertEquals(SaveContact.BadName, book.save("   ", anna))
        assertEquals(SaveContact.BadName, book.save("x".repeat(ContactRules.MAX_NAME + 1), anna))
        assertEquals(SaveContact.Saved, book.save("Anna", anna))
        assertEquals(SaveContact.NameTaken(anna), book.save("anna", mom))
    }

    @Test
    fun recentRecipientsComeFirst() = runTest {
        val book = book()
        book.save("Zed", mom)
        book.save("Anna", anna)
        assertEquals(listOf("Anna", "Zed"), book.contacts.value.map { it.name })
        clock = 5_000
        book.markUsed(mom)
        assertEquals(listOf("Zed", "Anna"), book.contacts.value.map { it.name })
    }

    @Test
    fun survivesARestartAndIsNotPlainText() = runTest {
        book().save("Mom ❤", mom)
        assertFalse(file.readBytes().decodeToString().contains(mom.checksummed))
        assertEquals("Mom ❤", book().nameOf(mom))
    }

    @Test
    fun renamingADeletedContactDoesNotBringItBack() = runTest {
        val book = book()
        book.save("Anna", anna)
        assertEquals(SaveContact.Saved, book.rename("Anna K", anna))
        assertEquals("Anna K", book.nameOf(anna))
        book.remove(anna)
        assertNull(book.rename("Anna", anna))
        assertNull(book.nameOf(anna))
        assertNull(book().nameOf(anna))
    }

    @Test
    fun aRenameStillChecksTheName() = runTest {
        val book = book()
        book.save("Anna", anna)
        book.save("Mom", mom)
        assertEquals(SaveContact.NameTaken(anna), book.rename("anna", mom))
        assertEquals(SaveContact.BadName, book.rename(" ", mom))
    }

    @Test
    fun anOversizedFileIsNotReadNorOverwritten() = runTest {
        book().save("Anna", anna)
        file.writeBytes(ByteArray(MAX_STORE_FILE_BYTES + 1))
        val book = book()
        assertEquals(emptyList<Contact>(), book.contacts.value)
        assertTrue(runCatching { book.save("Mom", mom) }.isFailure)
        assertEquals(MAX_STORE_FILE_BYTES + 1L, file.length())
    }

    @Test
    fun codecReadsAtMostItsLineCap() {
        val line = ContactCodec.encode(listOf(Contact("Anna", anna, 7))).decodeToString()
        val bytes = List(ContactCodec.MAX_LINES + 10) { line }.joinToString("\n").encodeToByteArray()
        assertEquals(ContactCodec.MAX_LINES, ContactCodec.decode(bytes).size)
    }

    @Test
    fun codecSkipsBrokenLines() {
        val good = ContactCodec.encode(listOf(Contact("Anna", anna, 7)))
        val bytes = good + "\nbroken line\n".encodeToByteArray()
        assertEquals(listOf(Contact("Anna", anna, 7)), ContactCodec.decode(bytes))
    }
}
