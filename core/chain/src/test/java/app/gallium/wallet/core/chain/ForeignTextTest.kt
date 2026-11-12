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
}
