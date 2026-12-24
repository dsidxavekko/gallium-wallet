package app.gallium.wallet.core.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.TrustWalletCoreHdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.duress_ffi.Admin
import uniffi.duress_ffi.Profile
import uniffi.duress_ffi.ProfileKind
import uniffi.duress_ffi.Vault
import uniffi.duress_ffi.VaultConfig

@RunWith(AndroidJUnit4::class)
class ProfiledSeedVaultTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val realPhrase = SeedPhrase.parse(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
    )!!
    private val realAddress = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val decoyPhrase = SeedPhrase.parse(
        "legal winner thank year wave sausage worth useful legal winner thank yellow",
    )!!
    private val decoyAddress = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val realPin = "482915"
    private val decoyPin = "730264"
    private val wrongPin = "000001"

    private lateinit var active: ActiveProfile
    private lateinit var paths: ProfilePaths

    /** A new vault over the same files, as after an app restart (the open wallet is forgotten). */
    private fun vault(): ProfiledSeedVault {
        active = ActiveProfile()
        return ProfiledSeedVault(context, active, paths, TrustWalletCoreHdWalletFactory())
    }

    @Before
    fun clean() {
        active = ActiveProfile()
        paths = ProfilePaths(context, active)
        File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).deleteRecursively()
        File(context.noBackupFilesDir, ProfilePaths.VAULT_DIR).deleteRecursively()
        paths.wipeDecoy()
    }

    /** The vault folder, without the lock file the library keeps next to the vault ("c7.lock"). */
    private fun vaultDirFiles(): Set<String> = paths.vaultDir().list()!!.filterNot { it.endsWith(".lock") }.toSet()

    /** A vault with a real wallet, unlocked as the real wallet. */
    private fun realOnly(): ProfiledSeedVault = vault().apply {
        save(realPhrase, realAddress, realPin.toCharArray())
        assertEquals(PinCheck.Ok(WalletProfile.REAL), unlock(realPin.toCharArray()))
    }

    /** A vault with both wallets, locked after a restart. */
    private fun both(): ProfiledSeedVault {
        realOnly().createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), decoyPin.toCharArray()).also {
            assertEquals(PinCheck.Ok(Unit), it)
        }
        return vault()
    }

    @Test
    fun theRealPinOpensTheRealWalletAndTheDecoyPinTheDecoy() {
        val vault = both()
        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock(realPin.toCharArray()))
        assertEquals(realAddress, vault.address())

        val afterRestart = vault()
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), afterRestart.unlock(decoyPin.toCharArray()))
        assertEquals(decoyAddress, afterRestart.address())
        assertTrue(afterRestart.hasWallet())
    }

    @Test
    fun withoutADecoyOnlyTheRealPinWorks() {
        val vault = realOnly()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.unlock(decoyPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock(realPin.toCharArray()))
    }

    @Test
    fun readPhraseReturnsThePhraseOfTheOpenWallet() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertEquals(PinCheck.Ok(realPhrase), vault.readPhrase(realPin.toCharArray()))

        val decoyVault = vault()
        decoyVault.unlock(decoyPin.toCharArray())
        assertEquals(PinCheck.Ok(decoyPhrase), decoyVault.readPhrase(decoyPin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), decoyVault.readPhrase(realPin.toCharArray()))
    }

    @Test
    fun aWrongPinCountsOnceForBothWallets() {
        val vault = both()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.unlock(wrongPin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 3), vault.unlock("000002".toCharArray()))
        // A right PIN of either wallet clears the shared counter.
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault.unlock(decoyPin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.unlock(wrongPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock(realPin.toCharArray()))
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.unlock(wrongPin.toCharArray()))
    }

    @Test
    fun fiveWrongTriesPauseBothWallets() {
        val vault = both()
        repeat(4) { vault.unlock(wrongPin.toCharArray()) }
        assertTrue(vault.unlock(wrongPin.toCharArray()) is PinCheck.LockedOut)
        assertTrue(vault.unlock(realPin.toCharArray()) is PinCheck.LockedOut)
        assertTrue(vault.unlock(decoyPin.toCharArray()) is PinCheck.LockedOut)
        assertTrue(vault().pinLockoutRemaining() > 0)
    }

    @Test
    fun theDecoyDoesNotGiveExtraGuesses() {
        val vault = both()
        // One try is one failure, not one per wallet: after three wrong tries two free ones are left, not none.
        repeat(2) { vault.unlock(wrongPin.toCharArray()) }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 2), vault.unlock(wrongPin.toCharArray()))
    }

    @Test
    fun createDecoyRejectsTheSamePin() {
        val vault = realOnly()
        try {
            vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), realPin.toCharArray())
            fail("The decoy PIN must differ from the real PIN")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse(vault.hasDecoy())
        assertNull(vault.decoyAddress())
    }

    @Test
    fun createDecoyWithAWrongRealPinCountsAndCreatesNothing() {
        val vault = realOnly()
        assertEquals(
            PinCheck.Wrong(freeAttemptsLeft = 4),
            vault.createDecoy(decoyPhrase, decoyAddress, wrongPin.toCharArray(), decoyPin.toCharArray()),
        )
        assertFalse(vault.hasDecoy())
    }

    @Test
    fun createDecoyTurnsTheRealBiometricsOff() {
        val vault = realOnly()
        // The biometric slot cannot be filled without a fingerprint; its file stands in for an enabled one.
        File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/bio.slot").writeBytes(byteArrayOf(2))
        assertTrue(vault.isBiometricsEnabled())

        assertEquals(PinCheck.Ok(Unit), vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), decoyPin.toCharArray()))
        assertFalse(vault.isBiometricsEnabled())
        assertNull(vault.biometricCipherForUnlock())
        assertFalse(File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/bio.slot").exists())
    }

    @Test
    fun theDecoyIsInvisibleFromInsideIt() {
        val vault = both()
        vault.unlock(decoyPin.toCharArray())
        assertFalse(vault.hasDecoy())
        assertNull(vault.decoyAddress())
        assertFalse(vault.isBiometricsEnabled())
        assertTrue(vault.hasWallet())
        try {
            vault.createDecoy(decoyPhrase, decoyAddress, decoyPin.toCharArray(), "958372".toCharArray())
            fail("The decoy cannot create a decoy")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun hasDecoyAndItsAddressAreVisibleFromTheRealWalletOnly() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertTrue(vault.hasDecoy())
        assertEquals(decoyAddress, vault.decoyAddress())
    }

    @Test
    fun removeDecoyStopsItsPinAndTakesTheWrongPinPath() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.removeDecoy(wrongPin.toCharArray()))
        assertTrue(vault.hasDecoy())

        assertEquals(PinCheck.Ok(Unit), vault.removeDecoy(realPin.toCharArray()))
        assertFalse(vault.hasDecoy())
        assertNull(vault.decoyAddress())
        assertEquals(setOf(ProfilePaths.VAULT_FILE), vaultDirFiles())

        val afterRestart = vault()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), afterRestart.unlock(decoyPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.REAL), afterRestart.unlock(realPin.toCharArray()))
        assertFalse(afterRestart.hasDecoy())
    }

    @Test
    fun aRemovedDecoyCanBeCreatedAgain() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        vault.removeDecoy(realPin.toCharArray())
        assertEquals(
            PinCheck.Ok(Unit),
            vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), "958372".toCharArray()),
        )
        val afterRestart = vault()
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), afterRestart.unlock("958372".toCharArray()))
    }

    @Test
    fun changeDecoyPinWorksAndTheOldOneStops() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertEquals(
            PinCheck.Ok(Unit),
            vault.changeDecoyPin(realPin.toCharArray(), decoyPin.toCharArray(), "958372".toCharArray()),
        )

        val afterRestart = vault()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), afterRestart.unlock(decoyPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), afterRestart.unlock("958372".toCharArray()))
        assertEquals(PinCheck.Ok(decoyPhrase), afterRestart.readPhrase("958372".toCharArray()))
    }

    @Test
    fun changeDecoyPinChecksBothOldPins() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertEquals(
            PinCheck.Wrong(freeAttemptsLeft = 4),
            vault.changeDecoyPin(wrongPin.toCharArray(), decoyPin.toCharArray(), "958372".toCharArray()),
        )
        // A right real PIN clears the count, so the wrong decoy PIN is the first failure again.
        assertEquals(
            PinCheck.Wrong(freeAttemptsLeft = 4),
            vault.changeDecoyPin(realPin.toCharArray(), wrongPin.toCharArray(), "958372".toCharArray()),
        )
        // The decoy still has its old PIN.
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    @Test
    fun changeDecoyPinRejectsTheRealPin() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        try {
            vault.changeDecoyPin(realPin.toCharArray(), decoyPin.toCharArray(), realPin.toCharArray())
            fail("The decoy PIN must differ from the real PIN")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    @Test
    fun checkNewPinWorksInBothDirections() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        // From the real wallet: is this the decoy's PIN?
        assertEquals(NewPinCheck.Taken, vault.checkNewPin(decoyPin.toCharArray()))
        assertEquals(NewPinCheck.Free, vault.checkNewPin("958372".toCharArray()))
        assertEquals(NewPinCheck.Free, vault.checkNewPin(realPin.toCharArray()))

        // From the decoy: is this the real PIN?
        val inDecoy = vault()
        inDecoy.unlock(decoyPin.toCharArray())
        assertEquals(NewPinCheck.Taken, inDecoy.checkNewPin(realPin.toCharArray()))
        assertEquals(NewPinCheck.Free, inDecoy.checkNewPin("958372".toCharArray()))
    }

    @Test
    fun checkNewPinIsFreeWithoutADecoy() {
        val vault = realOnly()
        assertEquals(NewPinCheck.Free, vault.checkNewPin(decoyPin.toCharArray()))
        assertEquals(NewPinCheck.Free, vault.checkNewPin(realPin.toCharArray()))
    }

    @Test
    fun guessingTheRealPinFromInsideTheDecoyIsCountedAndPaused() {
        val vault = both()
        vault.unlock(decoyPin.toCharArray())
        repeat(5) { vault.checkNewPin("11122$it".toCharArray()) }
        assertTrue(vault.pinLockoutRemaining() > 0)
        // While paused the check never says "free", so a guess cannot slip through unnoticed, and it isn't "taken".
        assertTrue(vault.checkNewPin(realPin.toCharArray()) is NewPinCheck.Paused)
    }

    @Test
    fun aDecoyLeavesNoFileOfItsOwn() {
        val vault = realOnly()
        val before = context.noBackupFilesDir.list()!!.toSet()
        val vaultSize = paths.vaultFile().length()
        assertEquals(PinCheck.Ok(Unit), vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), decoyPin.toCharArray()))
        // The decoy lives in a slot of the vault file, which has the same size with or without it.
        assertEquals(before, context.noBackupFilesDir.list()!!.toSet())
        assertEquals(setOf(ProfilePaths.VAULT_FILE), vaultDirFiles())
        assertEquals(vaultSize, paths.vaultFile().length())
        // The real wallet's PIN slot is in the vault too, not in a file of its own.
        val real = File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).list()!!.toSet()
        assertTrue("seed.enc" in real)
        assertFalse("pin.slot" in real)
        assertFalse(File(context.noBackupFilesDir, ProfilePaths.LEGACY_DECOY_DIR).exists())
    }

    @Test
    fun theDecoysPreferencesLiveInItsSlotAndSurviveARestart() = runBlocking {
        val vault = both()
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault.unlock(decoyPin.toCharArray()))
        val stores = ProfileDataStores(context, paths, active)
        val tutorial = booleanPreferencesKey("tutorial_done")
        stores.edit("settings") { it[tutorial] = true }
        // Written into the decoy's slot through its session: no DataStore file, the vault keeps its size.
        assertTrue(File(context.filesDir, "datastore").list().orEmpty().none { Regex("[0-9a-f]{32}\\.preferences_pb").matches(it) })
        assertEquals(16637L, paths.vaultFile().length())

        // The same decoy unlocked again in this process, then after a restart: the preference is still there.
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault.unlock(decoyPin.toCharArray()))
        assertEquals(true, stores.store("settings").data.first()[tutorial])
        val afterRestart = vault()
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), afterRestart.unlock(decoyPin.toCharArray()))
        assertEquals(true, ProfileDataStores(context, paths, active).store("settings").data.first()[tutorial])
        // The decoy still opens as the decoy: its kind and address in the slot were kept.
        assertEquals(decoyAddress, afterRestart.address())
        // The real wallet does not see it.
        assertEquals(PinCheck.Ok(WalletProfile.REAL), afterRestart.unlock(realPin.toCharArray()))
        assertEquals(null, ProfileDataStores(context, paths, active).store("settings").data.first()[tutorial])
    }

    @Test
    fun theDecoyCannotChangeItsOwnPin() {
        val vault = both()
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault.unlock(decoyPin.toCharArray()))
        try {
            vault.changePin(decoyPin.toCharArray(), "958372".toCharArray())
            fail("Only the real PIN can change a slot's PIN")
        } catch (_: UnsupportedOperationException) {
        }
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    @Test
    fun theRealPinCanBeChanged() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        assertEquals(PinCheck.Ok(Unit), vault.changePin(realPin.toCharArray(), "958372".toCharArray()))
        val afterRestart = vault()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), afterRestart.unlock(realPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.REAL), afterRestart.unlock("958372".toCharArray()))
        assertTrue(afterRestart.hasDecoy())
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    @Test
    fun aWalletOfTheOldFormatMovesIntoTheVaultAndItsOldDecoyIsDropped() {
        val now = { KeystoreSeedVault.deviceTime(context) }
        KeystoreSeedVault(context, now, WalletProfile.REAL).save(realPhrase, realAddress, realPin.toCharArray())
        KeystoreSeedVault(context, now, WalletProfile.DECOY).save(decoyPhrase, decoyAddress, decoyPin.toCharArray())
        assertFalse(paths.vaultFile().exists())

        val vault = vault()
        assertTrue(vault.hasWallet())
        assertEquals(realAddress, vault.address())
        // Before the move the old decoy PIN is a wrong PIN, and nothing changes.
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault.unlock(decoyPin.toCharArray()))
        assertFalse(paths.vaultFile().exists())

        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock(realPin.toCharArray()))
        assertTrue(paths.vaultFile().exists())
        assertFalse(File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/pin.slot").exists())
        assertFalse(File(context.noBackupFilesDir, ProfilePaths.LEGACY_DECOY_DIR).exists())
        assertFalse(vault.hasDecoy())
        assertTrue(vault.decoyNeedsSetupAgain())
        assertEquals(PinCheck.Ok(realPhrase), vault.readPhrase(realPin.toCharArray()))

        val afterRestart = vault()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), afterRestart.unlock(decoyPin.toCharArray()))
        assertEquals(PinCheck.Ok(WalletProfile.REAL), afterRestart.unlock(realPin.toCharArray()))
        assertTrue(afterRestart.decoyNeedsSetupAgain())
        assertEquals(PinCheck.Ok(Unit), afterRestart.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), decoyPin.toCharArray()))
        assertFalse(afterRestart.decoyNeedsSetupAgain())
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    @Test
    fun aWalletOfTheOldFormatWithoutADecoyNeedsNoNewDecoy() {
        KeystoreSeedVault(context, { KeystoreSeedVault.deviceTime(context) }, WalletProfile.REAL)
            .save(realPhrase, realAddress, realPin.toCharArray())
        val vault = vault()
        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault.unlock(realPin.toCharArray()))
        assertFalse(vault.decoyNeedsSetupAgain())
    }

    @Test
    fun guessingTheDecoyPinFromInsideTheRealWalletIsCountedAndPaused() {
        val vault = both()
        vault.unlock(realPin.toCharArray())
        repeat(5) { vault.checkNewPin("11122$it".toCharArray()) }
        assertTrue(vault.pinLockoutRemaining() > 0)
        assertTrue(vault.checkNewPin(decoyPin.toCharArray()) is NewPinCheck.Paused)
    }

    @Test
    fun aDamagedAddressFileOfTheRealWalletIsRepairedOnUnlock() {
        val vault = realOnly()
        File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/address").writeBytes(byteArrayOf(1, 2, 3))

        val restarted = vault()
        assertTrue(restarted.hasWallet())
        assertEquals(null, restarted.address())
        assertEquals(PinCheck.Ok(WalletProfile.REAL), restarted.unlock(realPin.toCharArray()))
        assertEquals(realAddress, restarted.address())
    }

    @Test
    fun aDeletedAddressFileKeepsTheWalletAndIsRebuiltOnUnlock() {
        realOnly()
        assertTrue(File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/address").delete())

        val restarted = vault()
        // Still a wallet: onboarding must not be offered over it, and save() must refuse.
        assertTrue(restarted.hasWallet())
        assertNull(restarted.address())
        try {
            restarted.save(decoyPhrase, decoyAddress, decoyPin.toCharArray())
            fail("A wallet already exists")
        } catch (_: IllegalStateException) {
        }
        assertEquals(PinCheck.Ok(WalletProfile.REAL), restarted.unlock(realPin.toCharArray()))
        assertEquals(realAddress, restarted.address())
    }

    @Test
    fun aLostDeviceKeyIsReportedAndTheTryIsNotCounted() {
        realOnly()
        // As after a Keystore reset: the key the vault was made with is gone (a new one is made on the next use).
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("gallium_device")

        val restarted = vault()
        assertTrue(restarted.hasWallet())
        repeat(3) {
            try {
                restarted.unlock(realPin.toCharArray())
                fail("A lost device key must not look like a wrong PIN")
            } catch (_: WalletUnreadableException) {
            }
        }
        assertEquals(0L, restarted.pinLockoutRemaining())
    }

    @Test
    fun weakPinsAreRefusedForEveryNewPin() {
        fun refused(block: () -> Unit) {
            try {
                block()
                fail("A weak PIN must be refused")
            } catch (_: IllegalArgumentException) {
            }
        }
        val weak = "000000"
        refused { vault().save(realPhrase, realAddress, weak.toCharArray()) }
        assertFalse(vault().hasWallet())
        val vault = realOnly()
        refused { vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), weak.toCharArray()) }
        refused { vault.changePin(realPin.toCharArray(), weak.toCharArray()) }
        vault.createDecoy(decoyPhrase, decoyAddress, realPin.toCharArray(), decoyPin.toCharArray())
        refused { vault.changeDecoyPin(realPin.toCharArray(), decoyPin.toCharArray(), weak.toCharArray()) }
        assertEquals(PinCheck.Ok(WalletProfile.DECOY), vault().unlock(decoyPin.toCharArray()))
    }

    /** The count of all wrong tries since the real wallet was last opened: the last field of the counter file. */
    private fun totalWrongTries(): Int {
        val bytes = File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/attempts").readBytes()
        return java.nio.ByteBuffer.wrap(bytes, bytes.size - 4, 4).int
    }

    @Test
    fun onlyTheRealWalletForgetsTheTotalOfWrongTries() {
        val vault = both()
        vault.unlock(wrongPin.toCharArray())
        vault.unlock(decoyPin.toCharArray())
        assertEquals(1, totalWrongTries())
        vault().unlock(realPin.toCharArray())
        assertEquals(0, totalWrongTries())
    }

    private fun <T> admin(block: (Admin) -> T): T {
        val config = VaultConfig(deviceSecret = DeviceSecret.get(context, vaultExists = true))
        return Vault.withFile(paths.vaultFile().path, config).openAdmin(realPin.toByteArray()).use(block)
    }

    @Test
    fun aDecoySlotLeftByACutShortSetupIsFreedAtTheNextRealUnlock() {
        realOnly()
        // As if the app had been killed between taking the slot and recording it.
        val orphanPin = "958372"
        admin { admin ->
            admin.addDecoy(
                orphanPin.toByteArray(),
                Profile(
                    decoyPhrase.reveal().encodeToByteArray(),
                    """{"k":"d","a":"${decoyAddress.checksummed}"}""".encodeToByteArray(),
                ),
            )
            admin.save(Profile(admin.profile().secret, """{"k":"r","u":true}""".encodeToByteArray()))
        }

        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault().unlock(realPin.toCharArray()))

        assertTrue(admin { admin -> admin.profiles().none { it.kind == ProfileKind.DECOY } })
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), vault().unlock(orphanPin.toCharArray()))
    }

    @Test
    fun whatACutShortMoveLeftBehindIsRemovedAtTheNextRealUnlock() {
        KeystoreSeedVault(context, { KeystoreSeedVault.deviceTime(context) }, WalletProfile.REAL)
            .save(realPhrase, realAddress, realPin.toCharArray())
        val pinSlot = File(context.noBackupFilesDir, "${ProfilePaths.REAL_DIR}/pin.slot")
        val saved = pinSlot.readBytes()
        vault().unlock(realPin.toCharArray())
        // As if the app had been killed right after the vault was made.
        pinSlot.writeBytes(saved)
        val legacyDecoy = File(context.noBackupFilesDir, ProfilePaths.LEGACY_DECOY_DIR).apply { mkdirs() }

        assertEquals(PinCheck.Ok(WalletProfile.REAL), vault().unlock(realPin.toCharArray()))

        assertFalse(pinSlot.exists())
        assertFalse(legacyDecoy.exists())
        assertEquals(PinCheck.Ok(realPhrase), vault().readPhrase(realPin.toCharArray()))
    }
}
