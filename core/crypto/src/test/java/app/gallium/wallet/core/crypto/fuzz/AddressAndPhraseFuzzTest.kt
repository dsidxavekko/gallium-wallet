package app.gallium.wallet.core.crypto.fuzz

import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.fuzz.Fuzz
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The checks that stand between a typo and lost money, and the one object that holds the recovery phrase. */
class AddressAndPhraseFuzzTest {

    private fun lowerHex(random: Random) = random.nextBytes(20).joinToString("") { "%02x".format(it) }

    private fun checksummed(random: Random) = EvmAddress.fromAnyCase("0x" + lowerHex(random)).checksummed

    @Test
    fun anyTextIsCheckedWithoutCrashing() = Fuzz.run("eip55-random") { random ->
        val result = Eip55.check(if (random.nextBoolean()) Fuzz.text(random, 60) else Fuzz.mutate(random, checksummed(random)))
        if (result is Eip55.Result.Valid) assertEquals(42, result.address.checksummed.length)
    }

    @Test
    fun aCorrectAddressIsAlwaysVerified() = Fuzz.run("eip55-correct") { random ->
        val address = checksummed(random)
        assertEquals(Eip55.Result.Valid(EvmAddress(address), checksumVerified = true).address, (Eip55.check(address) as Eip55.Result.Valid).address)
        // Any letter case without a checksum is accepted as the same address, but flagged as unverified.
        for (spelling in listOf(address.lowercase(), "0x" + address.substring(2).uppercase())) {
            val valid = Eip55.check(spelling) as Eip55.Result.Valid
            assertEquals(address, valid.address.checksummed)
            assertFalse(valid.checksumVerified)
        }
    }

    @Test
    fun flippingOneLetterCaseOfACheckedAddressIsCaught() = Fuzz.run("eip55-case-flip") { random ->
        val address = checksummed(random)
        val letters = address.indices.filter { it >= 2 && address[it].isLetter() }
        if (letters.isEmpty()) return@run
        val at = Fuzz.pick(random, letters)
        val flipped = address.substring(0, at) + (if (address[at].isUpperCase()) address[at].lowercaseChar() else address[at].uppercaseChar()) + address.substring(at + 1)
        val mixed = flipped.substring(2).any { it.isUpperCase() } && flipped.substring(2).any { it.isLowerCase() }
        if (mixed) assertEquals(Eip55.Result.BadChecksum, Eip55.check(flipped))
    }

    @Test
    fun mostTypedDigitMistakesAreCaught() {
        var caught = 0
        var total = 0
        Fuzz.run("eip55-typo", Fuzz.iterations(3_000)) { random ->
            val address = checksummed(random)
            val at = 2 + random.nextInt(40)
            val digits = "0123456789abcdef"
            val replacement = digits.filter { it != address[at].lowercaseChar() }.let { it[random.nextInt(it.length)] }
            val typo = address.substring(0, at) + replacement + address.substring(at + 1)
            total++
            if (Eip55.check(typo) != Eip55.Result.Valid(EvmAddress.fromAnyCase(typo), checksumVerified = true) &&
                Eip55.check(typo) is Eip55.Result.BadChecksum
            ) {
                caught++
            }
        }
        // The checksum is 40 bits of keccak spread over the letters: it catches the vast majority of single-character typos.
        assertTrue("caught $caught of $total", caught > total * 0.9)
    }

    @Test
    fun aPhraseTextIsParsedOrRefusedNeverCrashes() = Fuzz.run("seed-phrase-random") { random ->
        val words = (1..random.nextInt(30)).joinToString(Fuzz.pick(random, listOf(" ", "  ", "\n", "\t", "   "))) {
            if (random.nextInt(4) == 0) Fuzz.text(random, 8) else Fuzz.text(random, 8, "abcdefghijklmnopqrstuvwxyzABCDEFG")
        }
        val phrase = SeedPhrase.parse(words) ?: return@run
        assertTrue(phrase.words.size in SeedPhrase.ALLOWED_WORD_COUNTS)
        assertTrue(phrase.words.all { w -> w.isNotEmpty() && w.all { it in 'a'..'z' } })
    }

    @Test
    fun aPhraseNeverShowsItsWordsInText() = Fuzz.run("seed-phrase-tostring") { random ->
        val count = Fuzz.pick(random, listOf(12, 24))
        val words = List(count) { "w" + Fuzz.text(random, 7, "abcdefghijklmnopqrstuvwxyz") + "z" }
        val phrase = checkNotNull(SeedPhrase.parse(words.joinToString(" ")))
        val shown = phrase.toString()
        assertTrue("toString leaked: $shown", words.none { shown.contains(it) })
        assertEquals(phrase, SeedPhrase.parse(words.joinToString("  ").uppercase()))
    }

    @Test
    fun wrongWordCountsAreRefused() = Fuzz.run("seed-phrase-count") { random ->
        val count = (0..40).filter { it != 12 && it != 24 }.let { Fuzz.pick(random, it) }
        assertNull(SeedPhrase.parse(List(count) { "word" }.joinToString(" ").replace("0", "o")))
    }
}
