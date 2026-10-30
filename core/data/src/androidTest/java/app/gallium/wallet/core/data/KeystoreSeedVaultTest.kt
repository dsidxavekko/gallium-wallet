package app.gallium.wallet.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreSeedVaultTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phrase = SeedPhrase.parse(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
    )!!
    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")

    @Before
    fun clean() {
        File(context.noBackupFilesDir, "wallet").deleteRecursively()
    }

    @Test
    fun emptyVaultHasNoWallet() {
        val vault = KeystoreSeedVault(context)
        assertFalse(vault.hasWallet())
        assertNull(vault.address())
    }

    @Test
    fun savedPhraseDecryptsToTheSameWords() {
        KeystoreSeedVault(context).save(phrase, address)

        val reopened = KeystoreSeedVault(context)
        assertTrue(reopened.hasWallet())
        assertEquals(address, reopened.address())
        assertEquals(phrase, reopened.readPhrase())
    }

    @Test
    fun storedFileDoesNotContainPlainWords() {
        KeystoreSeedVault(context).save(phrase, address)
        val bytes = File(context.noBackupFilesDir, "wallet/seed.enc").readBytes().decodeToString()
        assertFalse(bytes.contains("abandon"))
    }

    @Test(expected = IllegalStateException::class)
    fun secondWalletIsRejected() {
        val vault = KeystoreSeedVault(context)
        vault.save(phrase, address)
        vault.save(phrase, address)
    }
}
