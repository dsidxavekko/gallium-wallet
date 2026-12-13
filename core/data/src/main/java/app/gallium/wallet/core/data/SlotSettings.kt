package app.gallium.wallet.core.data

import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The `settings` bytes of one vault slot: read and written through its open session. */
interface ProfileSettings {
    fun read(): ByteArray

    fun write(settings: ByteArray)
}

/**
 * The decoy wallet's preferences, kept inside its own vault slot (`settings`, under [PREFS]) instead of DataStore files
 * of its own. A decoy's own file would appear the first time the decoy saves anything, so two copies of the app's
 * data, taken before and after, would show that a second wallet was used. The vault file is rewritten on every unlock
 * anyway and never changes its size.
 *
 * One instance per decoy: when the same decoy is unlocked again, the new session is put underneath ([rebind]) so the
 * stores already handed out keep working. Everything else in the slot's settings (its kind and address) is kept.
 *
 * The slot is small (its phrase and these settings share 3,948 bytes). When a write does not fit, the stores in
 * [DISPOSABLE] (baselines and caches that rebuild themselves) are dropped and the write is tried again; if it still
 * fails, the change is kept for this session only and [unsaved] says so.
 */
class SlotSettings(io: ProfileSettings) {
    @Volatile
    private var io: ProfileSettings = io
    private val mutex = Mutex()
    private var root: JSONObject? = null
    private val stores = MutableStateFlow<Map<String, Preferences>>(emptyMap())
    private val _unsaved = MutableStateFlow(false)

    /**
     * True while some change lives only in memory because the slot refused it (closed session, or it no longer fits):
     * it is lost when the app closes. False again after the next write that succeeds (every write stores everything).
     */
    val unsaved: StateFlow<Boolean> = _unsaved.asStateFlow()

    /** Reads and writes go through [io] from now on: a new session of the same slot. */
    fun rebind(io: ProfileSettings) {
        this.io = io
    }

    /** The store named [base]: a DataStore whose contents live in the slot. [legacy] is its old file, moved in once. */
    fun store(base: String, legacy: File? = null): DataStore<Preferences> = SlotStore(base, legacy)

    private suspend fun load() {
        if (root != null) return
        val loaded = JSONObject(withContext(Dispatchers.IO) { io.read() }.decodeToString())
        stores.value = decodeAll(loaded.optJSONObject(PREFS))
        root = loaded
    }

    /** Writes [all] into the slot; on failure nothing in memory changes and the error goes to the caller. */
    private suspend fun persist(all: Map<String, Preferences>) {
        val next = JSONObject(checkNotNull(root).toString()).put(PREFS, encodeAll(all))
        withContext(Dispatchers.IO) { io.write(next.toString().encodeToByteArray()) }
        root = next
        stores.value = all
        _unsaved.value = false
    }

    /** False when the slot refused the write (nothing changed then). */
    private suspend fun tryPersist(all: Map<String, Preferences>): Boolean = try {
        persist(all)
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Under [mutex]: stores [all], the new contents of [base]. When the slot refuses, tries once more without the
     * disposable stores (never [base] itself); when that fails too, keeps [all] in memory for this session only.
     */
    private suspend fun save(base: String, all: Map<String, Preferences>) {
        if (tryPersist(all)) return
        val trimmed = all.filterKeys { it == base || it !in DISPOSABLE }
        if (trimmed.size < all.size && tryPersist(trimmed)) return
        // The slot refused the write (the decoy was closed meanwhile, or the settings no longer fit its 3,948 bytes):
        // keep the change for this session rather than crash the wallet.
        stores.value = all
        _unsaved.value = true
    }

    /**
     * Moves a 0.9.0 decoy file into the slot. Never fails the store: if the slot can't be read or refuses the write,
     * the old values are shown for this session and the file stays, so the move is tried again next time.
     */
    private suspend fun moveIn(base: String, legacy: File) = mutex.withLock {
        if (!legacy.exists()) return@withLock
        try {
            load()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withLock // the slot can't be read now; reading the store reports that itself
        }
        if (stores.value[base] == null) {
            val old = readLegacy(legacy) ?: return@withLock // unreadable now: try again next time, keep the file
            if (old.asMap().isNotEmpty()) {
                val all = stores.value + (base to old)
                if (!tryPersist(all)) {
                    stores.value = all
                    _unsaved.value = true
                    return@withLock
                }
            }
        } else if (_unsaved.value && !tryPersist(stores.value)) {
            // Another collector may have loaded these values into memory after a failed write.
            // Keep the only durable copy until the slot accepts them.
            return@withLock
        }
        legacy.delete()
    }

    private inner class SlotStore(private val base: String, private val legacy: File?) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow {
            legacy?.let { moveIn(base, it) }
            mutex.withLock { load() }
            emitAll(stores.map { it[base] ?: emptyPreferences() }.distinctUntilChanged())
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            legacy?.let { moveIn(base, it) }
            return mutex.withLock {
                load()
                val current = stores.value[base] ?: emptyPreferences()
                val next = transform(current)
                if (next != current) save(base, stores.value + (base to next))
                next
            }
        }
    }

    companion object {
        /** Key of the preferences in the slot's settings JSON. */
        const val PREFS = "p"

        /**
         * Stores that only hold baselines and caches, rebuilt by the next look: dropped first when the slot is full.
         * (The widget's last number, and the baselines of the money and suspicious-activity alerts.)
         */
        val DISPOSABLE = setOf("widget", "incoming", "watch")

        private suspend fun readLegacy(file: File): Preferences? {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            return try {
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }).data.first()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
        }

        internal fun encodeAll(all: Map<String, Preferences>): JSONObject = JSONObject().apply {
            all.toSortedMap().forEach { (base, prefs) -> if (prefs.asMap().isNotEmpty()) put(base, encode(prefs)) }
        }

        /** A store that can't be read (damaged, or written in a way this version doesn't know) starts empty. */
        internal fun decodeAll(json: JSONObject?): Map<String, Preferences> {
            json ?: return emptyMap()
            return json.keys().asSequence().mapNotNull { base ->
                runCatching { base to decode(json.getJSONObject(base)) }.getOrNull()
            }.toMap()
        }

        /** One preference per entry, its type in a one-letter prefix of the name ("b:tutorial_done"). */
        private fun encode(prefs: Preferences): JSONObject = JSONObject().apply {
            prefs.asMap().forEach { (key, value) ->
                when (value) {
                    is Boolean -> put("b:${key.name}", value)
                    is Int -> put("i:${key.name}", value)
                    is Long -> put("l:${key.name}", value)
                    is String -> put("s:${key.name}", value)
                    is Set<*> -> put("S:${key.name}", JSONArray(value.map { it as String }.sorted()))
                    is ByteArray -> put("B:${key.name}", Base64.encodeToString(value, Base64.NO_WRAP))
                    // No fractional types: the app keeps none, and money is never a float here.
                    else -> error("Unsupported preference type for ${key.name}")
                }
            }
        }

        private fun decode(json: JSONObject): Preferences {
            val prefs = mutablePreferencesOf()
            json.keys().forEach { entry ->
                val name = entry.substring(2)
                when (entry[0]) {
                    'b' -> prefs[booleanPreferencesKey(name)] = json.getBoolean(entry)
                    'i' -> prefs[intPreferencesKey(name)] = json.getInt(entry)
                    'l' -> prefs[longPreferencesKey(name)] = json.getLong(entry)
                    's' -> prefs[stringPreferencesKey(name)] = json.getString(entry)
                    'S' -> prefs[stringSetPreferencesKey(name)] = json.getJSONArray(entry).let { a -> List(a.length()) { a.getString(it) }.toSet() }
                    'B' -> prefs[byteArrayPreferencesKey(name)] = Base64.decode(json.getString(entry), Base64.NO_WRAP)
                    else -> Unit // a type a newer version wrote: skip it rather than fail the wallet
                }
            }
            return prefs.toPreferences()
        }
    }
}
