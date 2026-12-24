package app.gallium.wallet.core.data

import android.app.Application
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfiledStoresTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val active = ActiveProfile()
    private val paths = ProfilePaths(context, active)
    private val stores = ProfileDataStores(context, paths, active)
    private val settings = DataStoreAppSettings(stores)

    /** A decoy slot's settings in memory, as its vault session would keep them. */
    private class MemorySlot(var json: String = """{"k":"d","a":"0x00000000000000000000000000000000000000d1"}""") : ProfileSettings {
        var writes = 0

        override fun read() = json.encodeToByteArray()

        override fun write(settings: ByteArray) {
            writes++
            json = settings.decodeToString()
        }
    }

    private val slots = HashMap<String, MemorySlot>()

    /** Stands in for a decoy's vault session (the native library does not load under Robolectric). */
    private fun decoyStorage(seed: String, slot: ProfileSettings = slots.getOrPut(seed) { MemorySlot() }) = DecoyStorage(
        nameOf = { logical ->
            java.security.MessageDigest.getInstance("SHA-256").digest("$seed/$logical".toByteArray())
                .take(16).joinToString("") { "%02x".format(it) }
        },
        blobKey = ByteArray(32) { seed.hashCode().toByte() },
        slot = slot,
    )

    private fun decoyDataStoreFiles() = java.io.File(context.filesDir, "datastore").list().orEmpty()
        .filter { Regex("[0-9a-f]{32}\\.preferences_pb").matches(it) }

    init {
        paths.openDecoy(decoyStorage("first"))
    }

    @Test
    fun walletSettingsAreSeparatePerProfile() = runBlocking {
        settings.setTutorialDone(true)
        settings.setIncomingAlerts(true)
        settings.markActionUsed("send")
        assertTrue(settings.tutorialDone.first())

        active.set(WalletProfile.DECOY)
        assertFalse(settings.tutorialDone.first())
        assertFalse(settings.incomingAlerts.first())
        assertTrue(settings.usedActions.first().isEmpty())
        settings.setSuspiciousAlerts(true)
        settings.markCloudBackedUp(5L)

        active.set(WalletProfile.REAL)
        assertFalse(settings.suspiciousAlerts.first())
        assertEquals(null, settings.backupCheck.first().cloudBackedUpAt)
        assertTrue(settings.tutorialDone.first())
        assertEquals(setOf("send"), settings.usedActions.first())
    }

    @Test
    fun appearanceIsSharedByBothProfiles() = runBlocking {
        settings.setThemeMode(ThemeMode.BLACK)
        settings.setAccentColor(AccentColor.PINK)
        settings.setTotalCurrency(Fiat.EUR)
        settings.setSimpleMode(true)

        active.set(WalletProfile.DECOY)
        assertEquals(ThemeMode.BLACK, settings.themeMode.first())
        assertEquals(AccentColor.PINK, settings.accentColor.first())
        assertEquals(Fiat.EUR, settings.totalCurrency.first())
        assertTrue(settings.simpleMode.first())

        settings.setThemeMode(ThemeMode.LIGHT)
        active.set(WalletProfile.REAL)
        assertEquals(ThemeMode.LIGHT, settings.themeMode.first())
    }

    @Test
    fun switchingProfileReEmitsToACollector() = runBlocking {
        settings.setTutorialDone(true)
        val seen = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { settings.tutorialDone.toList(seen) }
        withTimeout(5_000) { while (seen.isEmpty()) kotlinx.coroutines.delay(10) }
        active.set(WalletProfile.DECOY)
        withTimeout(5_000) { while (seen.size < 2) kotlinx.coroutines.delay(10) }
        job.cancel()
        assertEquals(listOf(true, false), seen.toList())
    }

    @Test
    fun tokenChoicesAreSeparatePerProfile() = runBlocking {
        val tokens = DataStoreTokenVisibility(stores)
        val token = app.gallium.wallet.core.crypto.EvmAddress.fromAnyCase("0x" + "ab".repeat(20))
        tokens.setHidden(token, true)
        assertEquals(setOf(token), tokens.choices.first().hidden)

        active.set(WalletProfile.DECOY)
        assertTrue(tokens.choices.first().hidden.isEmpty())
        active.set(WalletProfile.REAL)
        assertEquals(setOf(token), tokens.choices.first().hidden)
    }

    @Test
    fun watchAndIncomingMemoryAreSeparatePerProfile() = runBlocking {
        val watch = DataStoreWatchStore(stores, ArcNetwork.TESTNET)
        val incoming = DataStoreIncomingStore(stores, ArcNetwork.TESTNET)
        watch.recordSent()
        incoming.markUsed(WalletProfile.REAL)

        active.set(WalletProfile.DECOY)
        assertEquals(0L, watch.ownSent(WalletProfile.DECOY))
        watch.recordSent()
        watch.recordSent()

        active.set(WalletProfile.REAL)
        assertEquals(1L, watch.ownSent(WalletProfile.REAL))
        assertEquals(2L, watch.ownSent(WalletProfile.DECOY))
        assertEquals(1L, incoming.read(WalletProfile.REAL).uses)
        assertEquals(0L, incoming.read(WalletProfile.DECOY).uses)
    }

    @Test
    fun incomingMemoryRoundTripsAndClears() = runBlocking {
        val incoming = DataStoreIncomingStore(stores, ArcNetwork.TESTNET)
        val usdc = checkNotNull(app.gallium.wallet.core.chain.Asset.USDC.parse("12.5"))
        val eurc = checkNotNull(app.gallium.wallet.core.chain.Asset.EURC.parse("0"))
        val shown = mapOf(app.gallium.wallet.core.chain.Asset.USDC to usdc, app.gallium.wallet.core.chain.Asset.EURC to eurc)
        assertEquals(null, incoming.read(WalletProfile.REAL).usesAtLook)
        incoming.saveAnnounced(WalletProfile.REAL, shown, 3)
        incoming.saveLook(WalletProfile.REAL, shown, 7)
        val read = incoming.read(WalletProfile.REAL)
        assertEquals(shown, read.announced)
        assertEquals(3L, read.announcedOwnSent)
        assertEquals(shown, read.balances)
        assertEquals(7L, read.usesAtLook)
        incoming.clear(WalletProfile.REAL)
        assertEquals(IncomingSnapshot(null), incoming.read(WalletProfile.REAL))
    }

    @Test
    fun aRemovedDecoyDoesNotLeaveItsOldSettingsInMemory() = runBlocking {
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)
        assertTrue(settings.tutorialDone.first())
        active.set(WalletProfile.REAL)

        // The Keystore part of the wipe can't run under Robolectric; the files and the open stores are handled first.
        runCatching { paths.wipeDecoy() }

        // A new decoy in the same process starts empty, not with what the old one had.
        paths.openDecoy(decoyStorage("second"))
        active.set(WalletProfile.DECOY)
        assertFalse(settings.tutorialDone.first())
        settings.setSuspiciousAlerts(true)
        assertTrue(settings.suspiciousAlerts.first())
        active.set(WalletProfile.REAL)
    }

    @Test
    fun decoyFilesHaveNeutralNamesAndGoAwayWithTheDecoy() = runBlocking {
        settings.setTutorialDone(true)
        java.io.File(paths.dir(WalletProfile.REAL), "contacts.enc").writeText("real")
        paths.vaultFile().writeText("vault")
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)
        val decoyFile = paths.file("contacts.enc")
        decoyFile.writeText("decoy")
        active.set(WalletProfile.REAL)

        // Named by the vault session: 32 hex characters next to the vault file, nothing that says "decoy" or "_2".
        assertTrue(Regex("[0-9a-f]{32}").matches(decoyFile.name))
        assertEquals(paths.vaultDir(), decoyFile.parentFile)
        val dataStores = java.io.File(context.filesDir, "datastore").list().orEmpty().toList()
        // The decoy's preferences live in its vault slot: no DataStore file of its own.
        assertTrue(decoyDataStoreFiles().isEmpty())
        assertTrue(dataStores.none { it.contains("_2") })

        runCatching { paths.wipeDecoy() }
        assertFalse(decoyFile.exists())
        assertTrue(paths.vaultFile().exists())
        assertTrue(java.io.File(paths.dir(WalletProfile.REAL), "contacts.enc").exists())
        assertTrue(java.io.File(context.filesDir, "datastore").list().orEmpty().none { Regex("[0-9a-f]{32}\\.preferences_pb").matches(it) })
        assertTrue(settings.tutorialDone.first())
        // Without the decoy's vault session its files cannot even be named.
        assertTrue(runCatching { paths.file("contacts.enc", WalletProfile.DECOY) }.isFailure)
    }

    @Test
    fun decoyPreferencesGoIntoItsVaultSlotAndNoFile() = runBlocking {
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)
        settings.markActionUsed("receive")
        settings.markCloudBackedUp(7L)
        active.set(WalletProfile.REAL)

        assertTrue(decoyDataStoreFiles().isEmpty())
        val slot = org.json.JSONObject(slots.getValue("first").json)
        // The decoy's kind and address stay as they were; the preferences sit next to them.
        assertEquals("d", slot.getString("k"))
        assertEquals("0x00000000000000000000000000000000000000d1", slot.getString("a"))
        val stored = slot.getJSONObject(SlotSettings.PREFS).getJSONObject("settings")
        assertEquals(true, stored.getBoolean("b:tutorial_done"))
        assertEquals(7L, stored.getLong("l:backup_cloud"))
        assertEquals("receive", stored.getJSONArray("S:used_actions").getString(0))
    }

    @Test
    fun theSameDecoyUnlockedAgainKeepsItsPreferences() = runBlocking {
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)
        active.set(WalletProfile.REAL)

        // A new session of the same decoy (another unlock): the stores already handed out keep working through it.
        val again = MemorySlot(slots.getValue("first").json)
        paths.openDecoy(decoyStorage("first", again))
        active.set(WalletProfile.DECOY)
        assertTrue(settings.tutorialDone.first())
        settings.setIncomingAlerts(true)
        assertTrue(settings.incomingAlerts.first())
        assertEquals(1, again.writes)
        active.set(WalletProfile.REAL)
    }

    @Test
    fun aDecoyFileFromGallium090IsMovedIntoTheSlot() = runBlocking {
        // What Gallium 0.9.0 left: the decoy's settings in a DataStore file named by its session.
        val name = paths.storeName("settings", WalletProfile.DECOY)
        val old = context.preferencesDataStoreFile(name)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope, produceFile = { old })
            .edit { it[androidx.datastore.preferences.core.booleanPreferencesKey("tutorial_done")] = true }
        scope.coroutineContext.job.cancelAndJoin()
        assertTrue(old.exists())

        active.set(WalletProfile.DECOY)
        assertTrue(settings.tutorialDone.first())
        active.set(WalletProfile.REAL)
        assertFalse(old.exists())
        assertTrue(org.json.JSONObject(slots.getValue("first").json).getJSONObject(SlotSettings.PREFS)
            .getJSONObject("settings").getBoolean("b:tutorial_done"))
    }

    @Test
    fun aSlotThatRefusesTheWriteDoesNotBreakTheWallet() = runBlocking {
        val full = object : ProfileSettings {
            override fun read() = """{"k":"d","a":"0x00000000000000000000000000000000000000d2"}""".encodeToByteArray()
            override fun write(settings: ByteArray) = throw IllegalStateException("does not fit")
        }
        paths.openDecoy(decoyStorage("full", full))
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)
        assertTrue(settings.tutorialDone.first())
        active.set(WalletProfile.REAL)
    }

    @Test
    fun aDamagedSettingsFileOpensWithDefaultsInsteadOfFailing() = runBlocking {
        context.preferencesDataStoreFile("settings").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(16) { -1 })
        assertEquals(ThemeMode.SYSTEM, settings.themeMode.first())
        assertFalse(settings.tutorialDone.first())
        settings.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
    }

    @Test
    fun aDamagedStoreOfOtherDataStartsEmpty() = runBlocking {
        context.preferencesDataStoreFile("tokens").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(16) { -1 })
        assertTrue(DataStoreTokenVisibility(stores).choices.first().hidden.isEmpty())
    }

    @Test
    fun aDamagedRateCacheIsOnlyAMissingRate() = runBlocking {
        context.preferencesDataStoreFile("fx").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(16) { -1 })
        val cache = DataStoreRateCache(context)
        assertEquals(null, cache.read())
        cache.write(CachedRate(java.math.BigDecimal("1.08"), 5L))
        assertEquals(CachedRate(java.math.BigDecimal("1.08"), 5L), cache.read())
    }

    @Test
    fun decoySealerUsesTheVaultKeyNotTheKeystore() {
        active.set(WalletProfile.DECOY)
        val sealer = paths.sealer("gallium_contacts")
        val sealed = sealer.seal("Mom".toByteArray())
        assertEquals("Mom", String(sealer.open(sealed)))
        // Another decoy (another vault session) cannot open it.
        paths.openDecoy(decoyStorage("other"))
        assertTrue(runCatching { sealer.open(sealed) }.isFailure)
        active.set(WalletProfile.REAL)
    }

    @Test
    fun sameFileIsOpenedOnce() {
        assertTrue(stores.store("settings") === stores.store("settings", WalletProfile.REAL))
        assertFalse(stores.store("settings", WalletProfile.REAL) === stores.store("settings", WalletProfile.DECOY))
    }

    @Test
    fun aClosedDecoyLeavesNothingInMemoryAndOpensAgain() = runBlocking {
        val first = decoyStorage("first")
        paths.openDecoy(first)
        active.set(WalletProfile.DECOY)
        settings.setTutorialDone(true)

        active.set(WalletProfile.REAL)
        paths.closeDecoy()

        assertThrows(IllegalStateException::class.java) { paths.decoySettings() }
        assertThrows(IllegalStateException::class.java) { first.keyFor("gallium_notes") }

        // Unlocked again: what the decoy had saved is read back from its slot.
        paths.openDecoy(decoyStorage("first"))
        active.set(WalletProfile.DECOY)
        assertTrue(settings.tutorialDone.first())
    }

    @Test
    fun aChangeTheDecoysSlotRefusesIsReportedOnlyWhileTheDecoyIsOpen() = runBlocking {
        val full = object : ProfileSettings {
            override fun read() = "{}".encodeToByteArray()

            override fun write(settings: ByteArray) = throw IllegalStateException("does not fit")
        }
        assertFalse(stores.unsaved.first())
        paths.openDecoy(decoyStorage("full", full))
        active.set(WalletProfile.DECOY)
        assertFalse(stores.unsaved.first())

        settings.setTutorialDone(true)
        assertTrue(stores.unsaved.first())

        active.set(WalletProfile.REAL)
        paths.closeDecoy()
        assertFalse(stores.unsaved.first())
    }
}
