package app.gallium.wallet.feature.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseEntryTest {

    private fun PhraseEntry.typeAll(text: String) = text.fold(this) { e, c -> e.type(c) }

    @Test
    fun `typing goes into the current slot, lowercase`() {
        val e = PhraseEntry.empty().typeAll("AbA")
        assertEquals("aba", e.words[0])
        assertEquals(0, e.current)
    }

    @Test
    fun `non letters are ignored and words stop at 8 letters`() {
        val e = PhraseEntry.empty().typeAll("a1 b-c").typeAll("defghijk")
        assertEquals("abcdefgh", e.words[0])
    }

    @Test
    fun `fill moves to the next slot`() {
        val e = PhraseEntry.empty().typeAll("aba").fill("abandon")
        assertEquals("abandon", e.words[0])
        assertEquals(1, e.current)
    }

    @Test
    fun `backspace on an empty slot goes back`() {
        val e = PhraseEntry.empty().fill("abandon").backspace()
        assertEquals(0, e.current)
        assertEquals("abando", e.backspace().words[0])
    }

    @Test
    fun `next stays on the last slot`() {
        var e = PhraseEntry.empty()
        repeat(20) { e = e.next() }
        assertEquals(11, e.current)
    }

    @Test
    fun `switching to 24 keeps typed words`() {
        val e = PhraseEntry.empty().fill("abandon").withCount(24)
        assertEquals(24, e.words.size)
        assertEquals("abandon", e.words[0])
        assertEquals(12, e.withCount(12).words.size)
    }

    @Test
    fun `pasting 24 words switches count and completes`() {
        val text = List(23) { "abandon" }.joinToString(" ") + "\nART"
        val e = PhraseEntry.empty(12).paste(text)
        assertEquals(24, e.words.size)
        assertEquals("art", e.words[23])
        assertTrue(e.isComplete)
    }

    @Test
    fun `partial paste fills from the start and points at the first empty slot`() {
        val e = PhraseEntry.empty().paste("legal winner thank")
        assertEquals(listOf("legal", "winner", "thank"), e.words.take(3))
        assertEquals(3, e.current)
        assertFalse(e.isComplete)
    }

    @Test
    fun `pasting one word fills the current slot and keeps the others`() {
        val e = PhraseEntry.empty().fill("legal").fill("winner").paste("thank\n")
        assertEquals(listOf("legal", "winner", "thank"), e.words.take(3))
        assertEquals(3, e.current)
    }

    @Test
    fun `pasted junk characters are stripped`() {
        val e = PhraseEntry.empty().paste("1. legal, 2. winner")
        assertEquals(listOf("legal", "winner"), e.words.take(2))
    }

    @Test
    fun `invalid positions skip the slot being typed and empty slots`() {
        val known = setOf("legal", "winner")
        val e = PhraseEntry.empty().fill("legal").fill("wrongx").fill("winner").typeAll("zz")
        assertEquals(setOf(1), e.invalidPositions { it in known })
    }

    @Test
    fun `toString hides words`() {
        assertFalse(PhraseEntry.empty().fill("legal").toString().contains("legal"))
    }

    @Test
    fun aPhraseInsideOtherTextIsFoundByItsChecksum() {
        val twelve = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        val e = PhraseEntry.empty().paste("my seed is $twelve thanks") { it.joinToString(" ") == twelve }
        assertEquals(twelve.split(" "), e.words)
    }

    @Test
    fun `a huge paste checks only the start of the text`() {
        var checks = 0
        val text = List(50_000) { "word" }.joinToString(" ")
        PhraseEntry.empty().paste(text) { checks++; false }
        assertTrue(checks <= 2 * PhraseEntry.MAX_PASTE_WORDS)
    }

    @Test
    fun `a phrase near the start of a long paste is still found`() {
        val phrase = List(12) { "abandon" }
        val text = "my words: " + phrase.joinToString(" ") + " " + List(5_000) { "noise" }.joinToString(" ")
        val e = PhraseEntry.empty().paste(text) { it == phrase }
        assertEquals(phrase, e.words)
    }
}
