package app.gallium.wallet.core.data

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The decoy's preferences inside its vault slot, when the slot is small or refuses writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SlotSettingsTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    /** A slot that refuses settings longer than [limit] bytes, like the vault's 3,948-byte budget. */
    private class SmallSlot(var limit: Int) : ProfileSettings {
        var json = """{"k":"d","a":"0x00000000000000000000000000000000000000d1"}"""

        override fun read() = json.encodeToByteArray()

        override fun write(settings: ByteArray) {
            if (settings.size > limit) throw IllegalStateException("ProfileTooLarge")
            json = settings.decodeToString()
        }
    }

    private val tutorial = booleanPreferencesKey("tutorial_done")
    private val hidden = stringSetPreferencesKey("hidden")
    private val balance = stringPreferencesKey("balance")

    @Test
    fun whenTheSlotIsFullTheBaselinesGoFirstAndTheChoiceIsKept() = runBlocking {
        val slot = SmallSlot(limit = 600)
        val settings = SlotSettings(slot)
        settings.store("widget").edit { it[balance] = "x".repeat(300) }
        assertTrue(JSONObject(slot.json).getJSONObject(SlotSettings.PREFS).has("widget"))

        settings.store("tokens").edit { it[hidden] = setOf("a".repeat(250)) }

        val stored = JSONObject(slot.json).getJSONObject(SlotSettings.PREFS)
        assertTrue(stored.has("tokens"))
        assertFalse(stored.has("widget"))
        assertFalse(settings.unsaved.value)
    }

    @Test
    fun aChangeThatCannotBeStoredIsKeptForTheSessionAndSaysSo() = runBlocking {
        val slot = SmallSlot(limit = 200)
        val settings = SlotSettings(slot)
        val tokens = settings.store("tokens")
        tokens.edit { it[hidden] = setOf("a".repeat(300)) }

        assertEquals(setOf("a".repeat(300)), tokens.data.first()[hidden])
        assertTrue(settings.unsaved.value)

        // A smaller change that fits stores everything again.
        tokens.edit { it[hidden] = setOf("b") }
        assertFalse(settings.unsaved.value)
        assertEquals(setOf("b"), SlotSettings(slot).store("tokens").data.first()[hidden])
    }

    @Test
    fun aDamagedStoreInTheSlotStartsEmptyAndTheOthersAreKept() = runBlocking {
        val slot = SmallSlot(limit = 4_000)
        slot.json = """{"k":"d","p":{"settings":{"b:tutorial_done":true},"tokens":"not an object"}}"""
        val settings = SlotSettings(slot)
        assertEquals(true, settings.store("settings").data.first()[tutorial])
        assertEquals(null, settings.store("tokens").data.first()[hidden])
    }

    @Test
    fun anOldDecoyFileThatNoLongerFitsIsShownAndKeptForNextTime() = runBlocking {
        val legacy = File(context.filesDir, "datastore/legacy-settings.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { legacy }).edit { it[balance] = "y".repeat(500) }
        scope.coroutineContext.job.cancelAndJoin()

        val slot = SmallSlot(limit = 200)
        val store = SlotSettings(slot).store("settings", legacy)
        assertEquals("y".repeat(500), store.data.first()[balance])
        assertTrue(legacy.exists())
        // A second collector must not mistake the in-memory fallback for a successful migration.
        assertEquals("y".repeat(500), store.data.first()[balance])
        assertTrue(legacy.exists())

        slot.limit = 4_000
        assertEquals("y".repeat(500), store.data.first()[balance])
        assertFalse(legacy.exists())
        assertEquals("y".repeat(500), SlotSettings(slot).store("settings").data.first()[balance])
    }
}
