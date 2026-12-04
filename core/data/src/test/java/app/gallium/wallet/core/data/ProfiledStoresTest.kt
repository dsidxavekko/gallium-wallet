package app.gallium.wallet.core.data

import android.app.Application
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /** Stands in for a decoy's vault session (the native library does not load under Robolectric). */
    private fun decoyStorage(seed: String) = DecoyStorage(
        nameOf = { logical ->
            java.security.MessageDigest.getInstance("SHA-256").digest("$seed/$logical".toByteArray())
                .take(16).joinToString("") { "%02x".format(it) }
        },
        blobKey = ByteArray(32) { seed.hashCode().toByte() },
    )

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
        incoming.markUsed(42L)

        active.set(WalletProfile.DECOY)
        assertEquals(0L, watch.ownSent())
        assertEquals(0L, incoming.read().usedAt)
        watch.recordSent()
        watch.recordSent()

        active.set(WalletProfile.REAL)
        assertEquals(1L, watch.ownSent())
        assertEquals(42L, incoming.read().usedAt)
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
        assertTrue(dataStores.any { Regex("[0-9a-f]{32}\\.preferences_pb").matches(it) })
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
}
