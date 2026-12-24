package app.gallium.wallet.core.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Known test vectors. Addresses are what MetaMask shows for these phrases (account 1, m/44'/60'/0'/0/0).
 */
@RunWith(AndroidJUnit4::class)
class HdWalletFactoryVectorsTest {

    private val factory = TrustWalletCoreHdWalletFactory()

    private fun phrase(text: String) = SeedPhrase.parse(text)!!

    @Test
    fun bip39AbandonAboutVector() {
        val p = phrase("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        assertTrue(factory.isValid(p))
        assertEquals("0x9858EfFD232B4033E47d90003D41EC34EcaEda94", factory.address(p).checksummed)
    }

    @Test
    fun hardhatDefaultVector() {
        val p = phrase("test test test test test test test test test test test junk")
        assertEquals("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266", factory.address(p).checksummed)
    }

    @Test
    fun badChecksumIsInvalid() {
        val p = phrase("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon")
        assertFalse(factory.isValid(p))
    }

    @Test
    fun wordOutsideWordlistIsInvalid() {
        val p = phrase("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon gallium")
        assertFalse(factory.isValid(p))
    }

    @Test
    fun twentyFourWordVectorIsValid() {
        val p = phrase(List(23) { "abandon" }.joinToString(" ") + " art")
        assertTrue(factory.isValid(p))
    }

    /** The address was derived with ethers 6.13.4. */
    @Test
    fun twentyFourWordPhraseGivesTheSameAddressAsOtherWallets() {
        val p = phrase(List(23) { "abandon" }.joinToString(" ") + " art")
        assertEquals("0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", factory.address(p).checksummed)
    }

    @Test
    fun wordlistLookup() {
        assertTrue(factory.isValidWord("abandon"))
        assertTrue(factory.isValidWord("zoo"))
        assertFalse(factory.isValidWord("gallium"))
        assertFalse(factory.isValidWord(""))
    }

    @Test
    fun suggestionsMatchPrefix() {
        val words = factory.suggest("aba")
        assertTrue("abandon" in words)
        assertTrue(words.all { it.startsWith("aba") })
        assertTrue(factory.suggest("").isEmpty())
        assertTrue(factory.suggest("xq").isEmpty())
        assertTrue(factory.suggest("a", limit = 4).size == 4)
    }

    @Test
    fun generatedPhrasesAreValidAndUnique() {
        val a = factory.generate(12)
        val b = factory.generate(12)
        assertEquals(12, a.words.size)
        assertTrue(factory.isValid(a))
        assertNotEquals(a, b)
        assertEquals(24, factory.generate(24).words.size)
    }
}
