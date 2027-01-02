package app.gallium.wallet.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.TrustWalletCoreHdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import java.io.File
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeNoException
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
    private val pin = "482915"

    private var time = DeviceTime(wallMillis = 1_000_000, elapsedMillis = 1_000, bootCount = 1)
    private fun vault() = KeystoreSeedVault(context, now = { time }, addressOf = TrustWalletCoreHdWalletFactory()::address)
    private fun advance(millis: Long) {
        time = time.copy(wallMillis = time.wallMillis + millis, elapsedMillis = time.elapsedMillis + millis)
    }

    @Before
    fun clean() {
        listOf("wallet", "s", "w2").forEach { File(context.noBackupFilesDir, it).deleteRecursively() }
    }

    @Test
    fun emptyVaultHasNoWallet() {
        val vault = vault()
        assertFalse(vault.hasWallet())
        assertNull(vault.address())
        assertFalse(vault.isBiometricsEnabled())
    }

    @Test
    fun savedPhraseDecryptsWithTheRightPin() {
        vault().save(phrase, address, pin.toCharArray())

        val reopened = vault()
        assertTrue(reopened.hasWallet())
        assertEquals(address, reopened.address())
        assertEquals(PinCheck.Ok(phrase), reopened.readPhrase(pin.toCharArray()))
        assertEquals(PinCheck.Ok(Unit), reopened.verifyPin(pin.toCharArray()))
    }

    private val addressFile get() = File(context.noBackupFilesDir, "wallet/address")

    @Test
    fun theAddressFileIsSealedNotPlainText() {
        vault().save(phrase, address, pin.toCharArray())
        assertFalse(addressFile.readBytes().decodeToString().contains(address.checksummed))
    }

    @Test
    fun aPlainTextAddressFileIsRepairedByThePin() {
        vault().save(phrase, address, pin.toCharArray())
        addressFile.writeText(address.checksummed) // the old format, or someone writing the file by hand

        // The wallet is still there, but nobody vouches for the address until the PIN has opened it.
        val reopened = vault()
        assertTrue(reopened.hasWallet())
        assertNull(reopened.address())
        assertEquals(PinCheck.Ok(Unit), reopened.verifyPin(pin.toCharArray()))
        assertEquals(address, reopened.address())
        assertEquals(address, vault().address())
    }

    @Test
    fun aChangedAddressFileIsRepairedByThePin() {
        vault().save(phrase, address, pin.toCharArray())
        val sealed = addressFile.readBytes()
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 1).toByte()
        addressFile.writeBytes(sealed)

        // The wallet is still there, but nobody vouches for the address until the PIN has opened it.
        val reopened = vault()
        assertTrue(reopened.hasWallet())
        assertNull(reopened.address())
        assertEquals(PinCheck.Ok(Unit), reopened.verifyPin(pin.toCharArray()))
        assertEquals(address, reopened.address())
        assertEquals(address, vault().address())
    }

    @Test
    fun aTruncatedAddressFileIsRepairedByThePin() {
        vault().save(phrase, address, pin.toCharArray())
        addressFile.writeBytes(addressFile.readBytes().copyOf(5))

        // The wallet is still there, but nobody vouches for the address until the PIN has opened it.
        val reopened = vault()
        assertTrue(reopened.hasWallet())
        assertNull(reopened.address())
        assertEquals(PinCheck.Ok(Unit), reopened.verifyPin(pin.toCharArray()))
        assertEquals(address, reopened.address())
        assertEquals(address, vault().address())
    }

    @Test
    fun anotherSealedFileCantStandInForTheAddress() {
        vault().save(phrase, address, pin.toCharArray())
        // Sealed by a different Keystore key (the contacts one), so the vault's key can't open it.
        addressFile.writeBytes(KeystoreSealer("gallium_test_other").seal(address.checksummed.encodeToByteArray()))

        // The wallet is still there, but nobody vouches for the address until the PIN has opened it.
        val reopened = vault()
        assertTrue(reopened.hasWallet())
        assertNull(reopened.address())
        assertEquals(PinCheck.Ok(Unit), reopened.verifyPin(pin.toCharArray()))
        assertEquals(address, reopened.address())
        assertEquals(address, vault().address())
    }

    @Test
    fun changingThePinKeepsTheWalletAndRetiresTheOldPin() {
        vault().save(phrase, address, pin.toCharArray())
        assertEquals(PinCheck.Ok(Unit), vault().changePin(pin.toCharArray(), "730264".toCharArray()))

        val reopened = vault()
        assertEquals(PinCheck.Ok(phrase), reopened.readPhrase("730264".toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), reopened.verifyPin(pin.toCharArray()))
    }

    @Test
    fun aWrongOldPinChangesNothingAndCounts() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.changePin("000001".toCharArray(), "730264".toCharArray()))
        assertEquals(PinCheck.Ok(phrase), vault.readPhrase(pin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.verifyPin("730264".toCharArray()))
    }

    @Test
    fun storedFilesDoNotContainPlainWordsOrPin() {
        vault().save(phrase, address, pin.toCharArray())
        File(context.noBackupFilesDir, "wallet").listFiles()!!.forEach { file ->
            val text = file.readBytes().decodeToString()
            assertFalse(file.name, text.contains("abandon"))
            assertFalse(file.name, text.contains(pin))
        }
    }

    @Test
    fun wrongPinIsRejectedAndCounted() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.readPhrase("000001".toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 3), vault.verifyPin("000002".toCharArray()))
        // A correct PIN resets the counter.
        assertEquals(PinCheck.Ok(Unit), vault.verifyPin(pin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.verifyPin("000003".toCharArray()))
    }

    @Test
    fun fiveWrongPinsPauseEvenTheRightOne() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        repeat(4) { vault.verifyPin("000001".toCharArray()) }
        assertEquals(PinCheck.LockedOut(30_000), vault.verifyPin("000001".toCharArray()))
        assertEquals(PinCheck.LockedOut(30_000), vault.verifyPin(pin.toCharArray()))

        // The pause survives restarting the app.
        advance(10_000)
        assertEquals(20_000L, vault().pinLockoutRemaining())

        advance(20_000)
        assertEquals(0L, vault().pinLockoutRemaining())
        assertEquals(PinCheck.Ok(Unit), vault().verifyPin(pin.toCharArray()))
    }

    @Test
    fun rightPinAfterFourWrongOnesWorksAndResetsTheCounter() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        repeat(4) { vault.verifyPin("000001".toCharArray()) }
        assertEquals(PinCheck.Ok(phrase), vault.readPhrase(pin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault().verifyPin("000002".toCharArray()))
    }

    @Test
    fun malformedPinCountsAsWrong() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.verifyPin("12".toCharArray()))
    }

    @Test(expected = IllegalStateException::class)
    fun secondWalletIsRejected() {
        val vault = vault()
        vault.save(phrase, address, pin.toCharArray())
        vault.save(phrase, address, pin.toCharArray())
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortPinIsRejectedOnSave() {
        vault().save(phrase, address, "1234".toCharArray())
    }

    /** The biometric key must refuse to work without a fresh biometric check. */
    @Test
    fun biometricKeyNeedsAuthentication() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        val cipher = try {
            vault.biometricCipherForEnroll()
        } catch (e: InvalidAlgorithmParameterException) {
            // No fingerprint enrolled on this emulator: the system refuses to create the key at all.
            assumeNoException(e)
            return
        }
        try {
            vault.enableBiometrics(cipher, pin.toCharArray())
            fail("Biometric key worked without authentication")
        } catch (_: GeneralSecurityException) {
            // Expected: "key user not authenticated".
        }
        assertFalse(vault.isBiometricsEnabled())
    }

    @Test
    fun aPinSlotAskingForAbsurdlyManyRoundsIsRefusedAtOnce() {
        vault().save(phrase, address, pin.toCharArray())
        val slot = File(context.noBackupFilesDir, "wallet/pin.slot")
        val bytes = slot.readBytes()
        // Layout: version(1) + memory(4) + passes(4)
        java.nio.ByteBuffer.wrap(bytes).putInt(5, Int.MAX_VALUE)
        slot.writeBytes(bytes)

        val started = System.nanoTime()
        try {
            vault().verifyPin(pin.toCharArray())
            fail("Expected the slot to be refused")
        } catch (_: WalletUnreadableException) {
            // A damaged slot is reported as unreadable storage, never as a wrong PIN, and without running the rounds.
        }
        assertTrue((System.nanoTime() - started) < 5_000_000_000L)
    }

    private val otherAddress = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val walletDir get() = File(context.noBackupFilesDir, "wallet")
    private val oldVault get() = File(context.noBackupFilesDir, "s/c7")

    /** Turns a saved wallet into what Gallium 0.9.0 to 0.11.0 left: the PIN in a vault file instead of pin.slot. */
    private fun leaveAWalletOfTheOldVault() {
        vault().save(phrase, address, pin.toCharArray())
        File(walletDir, "pin.slot").delete()
        oldVault.apply { parentFile!!.mkdirs() }.writeText("vault")
        File(walletDir, "history.enc").writeText("history")
        File(walletDir, "contacts.enc").writeText("contacts")
    }

    @Test
    fun aWalletOfTheOldVaultIsRecognisedAndLeftAlone() {
        leaveAWalletOfTheOldVault()
        val vault = vault()
        assertFalse(vault.hasWallet())
        assertNull(vault.address())
        assertEquals(OldWallet(address), vault.oldWallet())
        assertTrue(oldVault.exists())
    }

    @Test
    fun aPinSlotOfGallium08IsAnOldWalletToo() {
        vault().save(phrase, address, pin.toCharArray())
        File(walletDir, "pin.slot").writeBytes(byteArrayOf(2, 0, 0, 0, 16))
        assertFalse(vault().hasWallet())
        assertEquals(OldWallet(address), vault().oldWallet())
    }

    @Test
    fun restoringTheOldWalletKeepsItsDataAndRemovesTheVault() {
        leaveAWalletOfTheOldVault()
        vault().save(phrase, address, "730264".toCharArray())
        val restored = vault()
        assertTrue(restored.hasWallet())
        assertNull(restored.oldWallet())
        assertEquals(PinCheck.Ok(phrase), restored.readPhrase("730264".toCharArray()))
        assertFalse(oldVault.exists())
        assertTrue(File(walletDir, "history.enc").exists())
        assertTrue(File(walletDir, "contacts.enc").exists())
    }

    /** Its contacts, notes and history would show up in a wallet whose owner never proved to be the same person. */
    @Test
    fun anotherWalletIsRefusedWhileTheOldOneIsThere() {
        leaveAWalletOfTheOldVault()
        try {
            vault().save(phrase, otherAddress, pin.toCharArray())
            fail("Expected the other wallet to be refused")
        } catch (_: IllegalStateException) {
        }
        assertEquals(OldWallet(address), vault().oldWallet())
        assertTrue(File(walletDir, "history.enc").exists())
    }

    @Test
    fun aWalletInUseIsNeverErased() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        try {
            vault.eraseOldWallet()
            fail("Expected nothing to erase")
        } catch (_: IllegalStateException) {
        }
        assertEquals(PinCheck.Ok(phrase), vault.readPhrase(pin.toCharArray()))
    }

    /** Killed between the phrase and the PIN slot: nothing of it is a wallet, and there is no address yet. */
    @Test
    fun aSetupCutShortIsNeitherAWalletNorAnOldOne() {
        vault().save(phrase, address, pin.toCharArray())
        File(walletDir, "pin.slot").delete()
        File(walletDir, "address").delete()
        assertFalse(vault().hasWallet())
        assertNull(vault().oldWallet())
        vault().save(phrase, address, pin.toCharArray())
        assertEquals(PinCheck.Ok(phrase), vault().readPhrase(pin.toCharArray()))
    }

    /** With its address still there, its data may be too: nobody may start another wallet over it unasked. */
    @Test
    fun aWalletThatLostItsPinStorageIsAnOldOne() {
        vault().save(phrase, address, pin.toCharArray())
        File(walletDir, "pin.slot").delete()
        assertEquals(OldWallet(address), vault().oldWallet())
    }

    @Test
    fun anAddressLeftBehindNeverBecomesTheNewWallets() {
        vault().save(phrase, otherAddress, pin.toCharArray())
        listOf("pin.slot", "seed.enc").forEach { File(walletDir, it).delete() }
        vault().save(phrase, address, pin.toCharArray())
        assertEquals(address, vault().address())
    }

    @Test
    fun aDamagedPhraseFileIsToldAtUnlockAndCountsNoWrongPin() {
        vault().save(phrase, address, pin.toCharArray())
        val seed = File(walletDir, "seed.enc")
        seed.writeBytes(seed.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        repeat(6) {
            try {
                vault().verifyPin(pin.toCharArray())
                fail("Expected the phrase to be unreadable")
            } catch (_: WalletUnreadableException) {
            }
        }
        assertEquals(0L, vault().pinLockoutRemaining())
    }

    @Test
    fun aCleanupCutShortIsFinishedAtTheNextUnlock() {
        vault().save(phrase, address, pin.toCharArray())
        oldVault.apply { parentFile!!.mkdirs() }.writeText("vault")
        assertTrue(vault().hasWallet())
        vault().verifyPin(pin.toCharArray())
        assertFalse(oldVault.exists())
    }

    /** Never "no wallet": that would offer a fresh start over a wallet that is still there. */
    @Test
    fun aDamagedPinSlotIsUnreadableNotAWrongPin() {
        vault().save(phrase, address, pin.toCharArray())
        for (bytes in listOf(ByteArray(0), byteArrayOf(9), ByteArray(40) { 3 })) {
            File(walletDir, "pin.slot").writeBytes(bytes)
            assertTrue(vault().hasWallet())
            try {
                vault().verifyPin(pin.toCharArray())
                fail("Expected the slot to be refused")
            } catch (_: WalletUnreadableException) {
            }
        }
    }

    @Test
    fun aLostKeystoreKeyIsUnreadableNotAWrongPin() {
        vault().save(phrase, address, pin.toCharArray())
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("gallium_pin_wrap")
        try {
            vault().verifyPin(pin.toCharArray())
            fail("Expected the wallet to be unreadable")
        } catch (_: WalletUnreadableException) {
        }
    }

    /** Not a test of a limit that differs by phone, only a guard against a cost nobody would wait for. */
    @Test
    fun aPinCheckIsQuick() {
        val vault = vault().apply { save(phrase, address, pin.toCharArray()) }
        val started = System.nanoTime()
        vault.verifyPin(pin.toCharArray())
        val millis = (System.nanoTime() - started) / 1_000_000
        android.util.Log.i("PinCost", "PIN check: $millis ms")
        assertTrue("PIN check took $millis ms", millis < 5_000)
    }
}
