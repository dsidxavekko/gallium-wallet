package app.gallium.wallet.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretTextTest {

    /** A published BIP-39 test vector: holds no money. */
    private val phrase = "legal winner thank year wave sausage worth useful legal winner thank yellow"

    /**
     * Stands in for the BIP-39 English list (the real check is native code that doesn't load on the JVM): the vector's
     * words plus common words that are also on the list.
     */
    private val bip39 = phrase.split(' ').toSet() +
        setOf("about", "add", "after", "again", "also", "app", "button", "can", "dark", "easy", "hard", "mode", "please", "screen", "send", "slow", "very", "when", "work")
    private val isWord: (String) -> Boolean = { it in bip39 }

    private fun secret(text: String) = SecretText.looksSecret(text, isWord)

    @Test fun twelvePhraseWordsAreBlocked() = assertTrue(secret(phrase))

    @Test fun aPhraseInsideASentenceIsBlocked() = assertTrue(secret("Hi, my wallet is gone. My words: $phrase. Help!"))

    @Test fun aNumberedUpperCasePhraseIsBlocked() {
        val numbered = phrase.uppercase().split(' ').mapIndexed { i, w -> "${i + 1}. $w" }.joinToString("\n")
        assertTrue(secret(numbered))
    }

    @Test fun aPhraseCutToTenWordsIsStillBlocked() = assertTrue(secret(phrase.split(' ').take(10).joinToString(" ")))

    @Test fun nineWordsInARowAreAllowed() = assertFalse(secret(phrase.split(' ').take(9).joinToString(" ")))

    @Test fun aPhraseWithTwoWordsChangedIsStillBlocked() {
        val words = phrase.split(' ').toMutableList()
        words[3] = "yaer"
        words[8] = "legall"
        assertTrue(secret(words.joinToString(" ")))
    }

    @Test fun phraseWordsScatteredThroughProseAreAllowed() =
        assertFalse(secret("legal is the winner and thank you this year, the wave of sausage was worth it, useful to me"))

    @Test fun anOrdinarySentenceIsAllowed() =
        assertFalse(secret("Please add a dark mode to the app. The send button is very hard to find, and the screen is slow when I work."))

    @Test fun aPrivateKeyIsBlocked() {
        val key = "4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318"
        assertTrue(secret(key))
        assertTrue(secret("my key is 0x$key, is it safe?"))
        assertTrue(secret("KEY: 0X${key.uppercase()}"))
    }

    @Test fun anAddressIsAllowed() = assertFalse(secret("I sent money to 0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A and it never came."))

    @Test fun longerHexIsNotAKey() = assertFalse(secret("a".repeat(65)))

    @Test fun emptyTextIsAllowed() = assertFalse(secret(""))
}
