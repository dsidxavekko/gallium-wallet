package app.gallium.wallet.core.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForeignTextTest {

    @Test
    fun plainNamesStayAsTheyAre() {
        assertEquals("XyloRouter", ForeignText.clean("XyloRouter", 40))
        assertEquals("Transfer amount exceeds balance", ForeignText.clean("Transfer amount exceeds balance", 120))
    }

    @Test
    fun controlAndDirectionCharactersAreRemoved() {
        // U+202E (right-to-left override) makes "Router" read backwards on screen.
        assertEquals("Router", ForeignText.clean("‮Rou\u0000ter​", 40))
        assertEquals("Fake Router", ForeignText.clean("  Fake \n\t  Router  ", 40))
    }

    @Test
    fun longTextIsCut() {
        val cut = ForeignText.clean("A".repeat(500), 40)!!
        assertEquals(40, cut.length)
        assertEquals('…', cut.last())
    }

    @Test
    fun textWithALinkIsDropped() {
        for (text in listOf("Go to https://evil.example", "visit www.claim.money", "claim-usdc.xyz", "Support: t.me/helpdesk", "Revoke at revoke.app")) {
            assertNull(text, ForeignText.clean(text, 120))
        }
    }

    @Test
    fun emptyOrInvisibleIsNull() {
        assertNull(ForeignText.clean(null, 40))
        assertNull(ForeignText.clean("   ", 40))
        assertNull(ForeignText.clean("‮​", 40))
    }

    @Test
    fun emojiSurvive() {
        assertEquals("Thanks \uD83D\uDE4F for lunch \uD83C\uDF55", ForeignText.clean("Thanks \uD83D\uDE4F for lunch \uD83C\uDF55", 140))
        // Red heart with its variation selector, and a thumbs up with a skin tone.
        assertEquals("\u2764\uFE0F \uD83D\uDC4D\uD83C\uDFFD", ForeignText.clean("\u2764\uFE0F \uD83D\uDC4D\uD83C\uDFFD", 140))
    }

    @Test
    fun emojiJoinedWithAZeroWidthJoinerStayTogether() {
        // Family: man, woman, girl joined by U+200D.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(family, ForeignText.clean(family, 140))
    }

    @Test
    fun aJoinerThatIsNotBetweenEmojiIsStillRemoved() {
        assertEquals("ab", ForeignText.clean("a\u200Db", 140))
        assertEquals("\uD83D\uDE4F", ForeignText.clean("\u200D\uD83D\uDE4F\u200D", 140))
    }

    @Test
    fun aLoneHalfOfAnEmojiIsRemovedAndRightToLeftOverridesToo() {
        assertEquals("ab", ForeignText.clean("a\uD83Db", 140))
        assertEquals("abc", ForeignText.clean("a\u202Ebc", 140))
    }

    @Test
    fun cuttingNeverSplitsAnEmoji() {
        val text = "\uD83D\uDE4F".repeat(10)
        val cut = ForeignText.clean(text, 5)!!
        assertEquals("\uD83D\uDE4F".repeat(4) + "\u2026", cut)
    }
}
