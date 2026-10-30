package app.gallium.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SeedPhraseTest {

    private val twelve = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `parses 12 words`() {
        assertEquals(12, SeedPhrase.parse(twelve)!!.words.size)
    }

    @Test
    fun `parses 24 words`() {
        assertNotNull(SeedPhrase.parse(List(23) { "abandon" }.joinToString(" ") + " art"))
    }

    @Test
    fun `normalizes case and extra whitespace`() {
        val messy = "  ABANDON abandon\tabandon  abandon\nabandon abandon abandon abandon abandon abandon abandon About "
        assertEquals(SeedPhrase.parse(twelve), SeedPhrase.parse(messy))
    }

    @Test
    fun `rejects wrong word counts`() {
        assertNull(SeedPhrase.parse(""))
        assertNull(SeedPhrase.parse(List(11) { "abandon" }.joinToString(" ")))
        assertNull(SeedPhrase.parse(List(13) { "abandon" }.joinToString(" ")))
        assertNull(SeedPhrase.parse(List(18) { "abandon" }.joinToString(" ")))
    }

    @Test
    fun `rejects non-latin and digits`() {
        assertNull(SeedPhrase.parse(twelve.replace("about", "ab0ut")))
        assertNull(SeedPhrase.parse(twelve.replace("about", "абаут")))
    }

    @Test
    fun `toString never shows the words`() {
        val text = SeedPhrase.parse(twelve).toString()
        assertFalse(text.contains("abandon"))
    }
}
