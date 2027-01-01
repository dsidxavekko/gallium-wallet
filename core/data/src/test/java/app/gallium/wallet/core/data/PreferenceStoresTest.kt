package app.gallium.wallet.core.data

import android.app.Application
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class PreferenceStoresTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val stores = PreferenceStores(context)
    private val settings = DataStoreAppSettings(stores)

    @Test
    fun incomingMemoryRoundTripsAndClears() = runBlocking {
        val incoming = DataStoreIncomingStore(stores, ArcNetwork.TESTNET)
        val usdc = checkNotNull(app.gallium.wallet.core.chain.Asset.USDC.parse("12.5"))
        val eurc = checkNotNull(app.gallium.wallet.core.chain.Asset.EURC.parse("0"))
        val shown = mapOf(app.gallium.wallet.core.chain.Asset.USDC to usdc, app.gallium.wallet.core.chain.Asset.EURC to eurc)
        assertEquals(null, incoming.read().usesAtLook)
        incoming.saveAnnounced(shown, 3)
        incoming.saveLook(shown, 7)
        val read = incoming.read()
        assertEquals(shown, read.announced)
        assertEquals(3L, read.announcedOwnSent)
        assertEquals(shown, read.balances)
        assertEquals(7L, read.usesAtLook)
        incoming.clear()
        assertEquals(IncomingSnapshot(null), incoming.read())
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
    fun settingsAreReadBack() = runBlocking {
        settings.setThemeMode(ThemeMode.BLACK)
        settings.setAccentColor(AccentColor.PINK)
        settings.setTotalCurrency(Fiat.EUR)
        settings.setSimpleMode(true)
        settings.setTutorialDone(true)
        settings.markActionUsed("send")
        settings.markCloudBackedUp(5L)
        // A second reader of the same file, as another screen would be.
        val again = DataStoreAppSettings(stores)
        assertEquals(ThemeMode.BLACK, again.themeMode.first())
        assertEquals(AccentColor.PINK, again.accentColor.first())
        assertEquals(Fiat.EUR, again.totalCurrency.first())
        assertTrue(again.simpleMode.first())
        assertTrue(again.tutorialDone.first())
        assertEquals(setOf("send"), again.usedActions.first())
        assertEquals(5L, again.backupCheck.first().cloudBackedUpAt)
    }

    @Test
    fun tokenChoicesAreKept() = runBlocking {
        val tokens = DataStoreTokenVisibility(stores)
        val token = app.gallium.wallet.core.crypto.EvmAddress.fromAnyCase("0x" + "ab".repeat(20))
        tokens.setHidden(token, true)
        assertEquals(setOf(token), tokens.choices.first().hidden)
        tokens.setHidden(token, false)
        assertEquals(TokenChoices(hidden = emptySet(), shown = setOf(token)), tokens.choices.first())
    }

    @Test
    fun everyPaymentSentIsCounted() = runBlocking {
        val watch = DataStoreWatchStore(stores, ArcNetwork.TESTNET)
        assertEquals(0L, watch.ownSent())
        watch.recordSent()
        watch.recordSent()
        assertEquals(2L, watch.ownSent())
    }

    @Test
    fun sameFileIsOpenedOnce() {
        assertTrue(stores.store("settings") === stores.store("settings"))
    }
}
