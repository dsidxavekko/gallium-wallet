package app.gallium.wallet.core.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.gallium.wallet.core.chain.Fiat
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Theme the user picked. SYSTEM follows the device; BLACK is the dark theme with a pure black background. */
enum class ThemeMode { SYSTEM, LIGHT, DARK, BLACK }

/**
 * Where the app's colors come from: the wallpaper (Material You, the default) or a fixed [seed] color.
 * The seed is an ARGB value; the theme builds a full palette from it the same way Android does from a wallpaper.
 */
enum class AccentColor(val seed: Long?) {
    WALLPAPER(null),
    BLUE(0xFF3F6FB5),
    GREEN(0xFF2E7D5B),
    PURPLE(0xFF6750A4),
    ORANGE(0xFFB8621B),
    PINK(0xFFAD4373),
}

/** Plain app preferences (nothing secret lives here). */
interface AppSettings {
    val themeMode: Flow<ThemeMode>

    suspend fun setThemeMode(mode: ThemeMode)

    /** Accent colors. Wallpaper by default. */
    val accentColor: Flow<AccentColor>

    suspend fun setAccentColor(accent: AccentColor)

    /** Currency of the total balance on Home. Dollars by default. */
    val totalCurrency: Flow<Fiat>

    suspend fun setTotalCurrency(currency: Fiat)

    /** The first-transfer tutorial was finished or dismissed: Home stops offering it (Settings still can). */
    val tutorialDone: Flow<Boolean>

    suspend fun setTutorialDone(done: Boolean)

    /** Notify when money arrives (checked in the background). Off by default: it costs battery and shows on the lock screen. */
    val incomingAlerts: Flow<Boolean>

    suspend fun setIncomingAlerts(enabled: Boolean)

    /** Warn about activity the person didn't start (see [SuspiciousActivity]). Off by default, like [incomingAlerts]. */
    val suspiciousAlerts: Flow<Boolean>

    suspend fun setSuspiciousAlerts(enabled: Boolean)

    /**
     * Simple mode: the app shows only what a beginner needs (dollars, Send, Receive) and tucks the rest away.
     * It only hides screens and rows; every safety check and warning stays. Off by default.
     */
    val simpleMode: Flow<Boolean>

    suspend fun setSimpleMode(enabled: Boolean)

    /**
     * Actions the person has already tried (their [SimpleHints] keys): Simple mode explains each one once.
     * Kept even while Simple mode is off, so turning it on later doesn't repeat what they already know.
     */
    val usedActions: Flow<Set<String>>

    suspend fun markActionUsed(action: String)

    /** When the recovery phrase was last checked (see [BackupReminder]). */
    val backupCheck: Flow<BackupCheckState>

    /** Starts the reminder clock the first time it is called; later calls change nothing. */
    suspend fun startBackupClock(now: Long)

    /** The person passed the phrase check: the next reminder is [BackupReminder.REPEAT_AFTER_DAYS] away. */
    suspend fun markBackupChecked(now: Long)

    suspend fun snoozeBackupReminder(until: Long)

    /** A locked copy of the phrase was saved to Google Drive. */
    suspend fun markCloudBackedUp(now: Long) = Unit

    /** The Home card that offers to turn on payment notes was answered (turned on, already on, or dismissed): never offer again. */
    val notesCardDone: Flow<Boolean> get() = flowOf(true)

    suspend fun markNotesCardDone() = Unit

    /**
     * Payments of at least this many whole dollars or euros are asked about once more before PIN or fingerprint; null
     * when that is off (the default). It guards against a slip, not against a thief.
     */
    val bigPayment: Flow<Int?> get() = flowOf(null)

    suspend fun setBigPayment(amount: Int?) = Unit
}

/**
 * Settings in two groups. Appearance and device preferences are shared by both wallets so they look identical:
 * theme, accent color, total currency and simple mode. They always live in the real wallet's "settings" store.
 * Everything about a wallet is kept per profile (the decoy wallet gets its own store): tutorial state, both alert
 * switches, tried actions, the big-payment question, and the backup reminder and Drive backup state.
 */
@Singleton
class DataStoreAppSettings @Inject constructor(private val stores: ProfileDataStores) : AppSettings {

    private val shared = stores.store(STORE, WalletProfile.REAL)

    /** The shared settings; the defaults when the file can't be read, so the app still opens and draws its theme. */
    private val sharedData = shared.data.emptyOnReadError()

    override val themeMode: Flow<ThemeMode> = sharedData
        .map { prefs -> prefs[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM }
        .distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) {
        shared.edit { it[THEME] = mode.name }
    }

    override val accentColor: Flow<AccentColor> = sharedData
        .map { prefs -> prefs[ACCENT]?.let { name -> AccentColor.entries.firstOrNull { it.name == name } } ?: AccentColor.WALLPAPER }
        .distinctUntilChanged()

    override suspend fun setAccentColor(accent: AccentColor) {
        shared.edit { it[ACCENT] = accent.name }
    }

    override val totalCurrency: Flow<Fiat> = sharedData
        .map { prefs -> prefs[CURRENCY]?.let { name -> Fiat.entries.firstOrNull { it.name == name } } ?: Fiat.USD }
        .distinctUntilChanged()

    override suspend fun setTotalCurrency(currency: Fiat) {
        shared.edit { it[CURRENCY] = currency.name }
    }

    override val tutorialDone: Flow<Boolean> = stores.data(STORE).map { it[TUTORIAL_DONE] ?: false }.distinctUntilChanged()

    override suspend fun setTutorialDone(done: Boolean) {
        stores.edit(STORE) { it[TUTORIAL_DONE] = done }
    }

    override val incomingAlerts: Flow<Boolean> = stores.data(STORE).map { it[INCOMING_ALERTS] ?: false }.distinctUntilChanged()

    override suspend fun setIncomingAlerts(enabled: Boolean) {
        stores.edit(STORE) { it[INCOMING_ALERTS] = enabled }
    }

    override val suspiciousAlerts: Flow<Boolean> = stores.data(STORE).map { it[SUSPICIOUS_ALERTS] ?: false }.distinctUntilChanged()

    override suspend fun setSuspiciousAlerts(enabled: Boolean) {
        stores.edit(STORE) { it[SUSPICIOUS_ALERTS] = enabled }
    }

    override val simpleMode: Flow<Boolean> = sharedData.map { it[SIMPLE_MODE] ?: false }.distinctUntilChanged()

    override suspend fun setSimpleMode(enabled: Boolean) {
        shared.edit { it[SIMPLE_MODE] = enabled }
    }

    override val usedActions: Flow<Set<String>> = stores.data(STORE).map { it[USED_ACTIONS] ?: emptySet() }.distinctUntilChanged()

    override suspend fun markActionUsed(action: String) {
        stores.edit(STORE) { it[USED_ACTIONS] = (it[USED_ACTIONS] ?: emptySet()) + action }
    }

    override val backupCheck: Flow<BackupCheckState> = stores.data(STORE)
        .map { BackupCheckState(startedAt = it[BACKUP_STARTED], checkedAt = it[BACKUP_CHECKED], snoozedUntil = it[BACKUP_SNOOZED], cloudBackedUpAt = it[BACKUP_CLOUD]) }
        .distinctUntilChanged()

    override suspend fun startBackupClock(now: Long) {
        stores.edit(STORE) { if (it[BACKUP_STARTED] == null) it[BACKUP_STARTED] = now }
    }

    override suspend fun markBackupChecked(now: Long) {
        stores.edit(STORE) {
            it[BACKUP_CHECKED] = now
            it.remove(BACKUP_SNOOZED)
        }
    }

    override suspend fun snoozeBackupReminder(until: Long) {
        stores.edit(STORE) { it[BACKUP_SNOOZED] = until }
    }

    override suspend fun markCloudBackedUp(now: Long) {
        stores.edit(STORE) { it[BACKUP_CLOUD] = now }
    }

    override val notesCardDone: Flow<Boolean> = stores.data(STORE).map { it[NOTES_CARD_DONE] ?: false }.distinctUntilChanged()

    override suspend fun markNotesCardDone() {
        stores.edit(STORE) { it[NOTES_CARD_DONE] = true }
    }

    override val bigPayment: Flow<Int?> = stores.data(STORE).map { prefs -> prefs[BIG_PAYMENT]?.takeIf { it > 0 } }.distinctUntilChanged()

    override suspend fun setBigPayment(amount: Int?) {
        stores.edit(STORE) { if (amount == null) it.remove(BIG_PAYMENT) else it[BIG_PAYMENT] = amount }
    }

    private companion object {
        const val STORE = "settings"
        val BIG_PAYMENT = intPreferencesKey("big_payment")
        val BACKUP_STARTED = longPreferencesKey("backup_started")
        val BACKUP_CHECKED = longPreferencesKey("backup_checked")
        val BACKUP_SNOOZED = longPreferencesKey("backup_snoozed")
        val BACKUP_CLOUD = longPreferencesKey("backup_cloud")
        val NOTES_CARD_DONE = booleanPreferencesKey("notes_card_done")
        val INCOMING_ALERTS = booleanPreferencesKey("incoming_alerts")
        val SUSPICIOUS_ALERTS = booleanPreferencesKey("suspicious_alerts")
        val SIMPLE_MODE = booleanPreferencesKey("simple_mode")
        val USED_ACTIONS = stringSetPreferencesKey("used_actions")
        val TUTORIAL_DONE = booleanPreferencesKey("tutorial_done")
        val THEME = stringPreferencesKey("theme")
        val ACCENT = stringPreferencesKey("accent")
        val CURRENCY = stringPreferencesKey("total_currency")
    }
}
