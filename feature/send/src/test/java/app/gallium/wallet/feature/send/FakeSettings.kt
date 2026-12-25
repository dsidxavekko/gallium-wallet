package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.ThemeMode
import kotlinx.coroutines.flow.flowOf

/** Send only reads from which sum it asks twice. */
internal class FakeSettings(big: Int? = null) : AppSettings {
    override val bigPayment = flowOf(big)
    override val themeMode = flowOf(ThemeMode.SYSTEM)
    override suspend fun setThemeMode(mode: ThemeMode) = Unit
    override val accentColor = flowOf(AccentColor.WALLPAPER)
    override suspend fun setAccentColor(accent: AccentColor) = Unit
    override val totalCurrency = flowOf(Fiat.USD)
    override suspend fun setTotalCurrency(currency: Fiat) = Unit
    override val tutorialDone = flowOf(true)
    override suspend fun setTutorialDone(done: Boolean) = Unit
    override val incomingAlerts = flowOf(false)
    override suspend fun setIncomingAlerts(enabled: Boolean) = Unit
    override val suspiciousAlerts = flowOf(false)
    override suspend fun setSuspiciousAlerts(enabled: Boolean) = Unit
    override val simpleMode = flowOf(false)
    override suspend fun setSimpleMode(enabled: Boolean) = Unit
    override val usedActions = flowOf(emptySet<String>())
    override suspend fun markActionUsed(action: String) = Unit
    override val backupCheck = flowOf(BackupCheckState())
    override suspend fun startBackupClock(now: Long) = Unit
    override suspend fun markBackupChecked(now: Long) = Unit
    override suspend fun snoozeBackupReminder(until: Long) = Unit
}
