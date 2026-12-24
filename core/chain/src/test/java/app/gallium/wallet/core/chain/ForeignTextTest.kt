package app.gallium.wallet.core.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        for (text in listOf("Go to https://evil.example", "visit www.claim.money", "claim-usdc.xyz", "Support: t.me/helpdesk", "Revoke at revoke.app", "free-airdrop.click", "usdc-bonus.pro")) {
            assertNull(text, ForeignText.clean(text, 120))
        }
    }

    @Test
    fun newerEndingsOtherDotsAndLookAlikeLettersDoNotHideALink() {
        val links = listOf(
            "claim-usdc.help", "usdc.support", "pay-usdc.bot",
            "claim-usdc\u3002com", "claim-usdc\uFF61com", "claim-usdc\uFF0Ecom", "claim-usdc\u2024com",
            "\u0441l\u0430im-usdc.\u0441\u043Em", // Cyrillic letters in "claim-usdc.com"
            "\uFF43laim-usdc.com",
            // Endings that are on no list.
            "drain-wallet.quest", "REVOKE.QUEST", "usdc.xn--p1ai", "\u043F\u0440\u0438\u0437.\u0440\u0444",
        )
        for (text in links) {
            assertNull(text, ForeignText.clean("Go to $text", 120))
            assertTrue(text, ForeignText.hasLinkOrAddress(text))
        }
    }

    @Test
    fun ordinaryTextWithDotsStays() {
        val texts = listOf(
            "Router v1.2", "Send 10.50 USDC", "10.50USDC", "Use a token, e.g. USDC", "That is, i.e. this", "Thanks.See you",
            "U.S. Dollar", "Dinner at 7 p.m. today", "SafeERC20.safeTransferFrom failed", "Wait... done", "No. 1 Vault",
            "\u5B8C\u6210\u3002ok", // Chinese full stop followed by "ok"
        )
        for (text in texts) {
            assertEquals(text, ForeignText.clean(text, 120))
            assertFalse(text, ForeignText.hasLinkOrAddress(text))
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

    @Test
    fun otherScriptsSurvive() {
        val chinese = "\u8C22\u8C22\u4F60\u7684\u5348\u9910" // 谢谢你的午餐
        val japanese = "\u3042\u308A\u304C\u3068\u3046\u30FB\u30E9\u30F3\u30C1" // ありがとう・ランチ
        val arabic = "\u0634\u0643\u0631\u0627\u064B \u0639\u0644\u0649 \u0627\u0644\u063A\u062F\u0627\u0621 \u0661\u0662\u0663" // شكراً على الغداء ١٢٣
        val hebrew = "\u05EA\u05D5\u05D3\u05D4" // תודה
        val ukrainian = "\u0414\u044F\u043A\u0443\u044E \u0437\u0430 \u043E\u0431\u0456\u0434"
        for (text in listOf(chinese, japanese, arabic, hebrew, ukrainian)) assertEquals(text, ForeignText.clean(text, 140))
    }

    @Test
    fun persianHalfSpaceIsKeptBetweenLetters() {
        val persian = "\u0645\u06CC\u200C\u062E\u0648\u0627\u0647\u0645" // می‌خواهم
        assertEquals(persian, ForeignText.clean(persian, 140))
    }

    @Test
    fun aHalfSpaceOutsideAWordIsStillRemoved() {
        assertEquals("a b", ForeignText.clean("a\u200C b", 140))
        assertEquals("a b", ForeignText.clean("a \u200Cb", 140))
        assertEquals("ab", ForeignText.clean("\u200Cab\u200C", 140))
    }

    @Test
    fun cleanKeepingLinksKeepsTheLinkForTheCallerToDecide() {
        assertNull(ForeignText.clean("Visit claim-usdc.xyz now", 140))
        assertEquals("Visit claim-usdc.xyz now", ForeignText.cleanKeepingLinks("Visit claim-usdc.xyz now", 140))
        assertNull(ForeignText.cleanKeepingLinks("\u200B\u202E", 140))
    }

    @Test
    fun spotsLinksAndAddresses() {
        assertTrue(ForeignText.hasLinkOrAddress("go to https://example.org"))
        assertTrue(ForeignText.hasLinkOrAddress("send to 0x0387fdc1e5096B3A370991c47E5877190b2c4f39"))
        assertTrue(ForeignText.hasLinkOrAddress("0x0387fd"))
        assertFalse(ForeignText.hasLinkOrAddress("Thanks for dinner! \uD83C\uDF5D"))
        assertFalse(ForeignText.hasLinkOrAddress("it costs 0x2 more"))
    }

    @Test
    fun anAddressInAContractNameStillShows() {
        assertEquals("Pool 0x0387fdc1", ForeignText.clean("Pool 0x0387fdc1", 40))
    }
}
