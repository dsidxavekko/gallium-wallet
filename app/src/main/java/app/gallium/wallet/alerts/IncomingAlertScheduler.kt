package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.IncomingStore
import app.gallium.wallet.core.data.WalletWatcher
import app.gallium.wallet.core.data.WatchStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import app.gallium.wallet.core.data.backgroundScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the background check running exactly while at least one alert switch in Settings is on (money received,
 * suspicious activity). Android's shortest repeat for background work is 15 minutes, so alerts can be that late.
 */
@Singleton
class IncomingAlertScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
    private val store: IncomingStore,
    private val watchStore: WatchStore,
    private val watcher: WalletWatcher,
    private val profile: ActiveProfile,
) {
    private val scope = backgroundScope(Dispatchers.Default)

    fun start() {
        scope.launch {
            combine(settings.incomingAlerts, settings.suspiciousAlerts) { incoming, suspicious -> incoming || suspicious }
                .distinctUntilChanged()
                .collect { enabled ->
                    // The decoy wallet has no alerts, and its own (empty) settings must not cancel the real wallet's work.
                    if (profile.isDecoy) return@collect
                    val work = WorkManager.getInstance(context)
                    // The check used to be named after the money alert alone.
                    work.cancelUniqueWork(LEGACY_WORK_NAME)
                    if (enabled) {
                        val request = PeriodicWorkRequestBuilder<WalletWatchWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                            .build()
                        work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
                    } else {
                        work.cancelUniqueWork(WORK_NAME)
                        // What was remembered from before would announce old news if alerts are turned on again later.
                        store.clear()
                        watchStore.clear()
                    }
                }
        }
    }

    /** The person opened or left the app: changes up to now are theirs, not news. */
    fun appUsed() {
        if (profile.isDecoy) return
        scope.launch { watcher.markAppUsed() }
    }

    /**
     * The person left the app. The next regular look may be 15 minutes away and would treat everything since
     * they left as their own, so money arriving right after would never be announced. A one-off look a few
     * seconds from now takes the new baseline instead (it stays quiet because the app was just used).
     */
    fun appLeft() {
        if (profile.isDecoy) return
        scope.launch {
            watcher.markAppUsed()
            if (!settings.incomingAlerts.first() && !settings.suspiciousAlerts.first()) return@launch
            val request = OneTimeWorkRequestBuilder<WalletWatchWorker>()
                .setInitialDelay(BASELINE_DELAY_SECONDS, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(BASELINE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }

    private companion object {
        const val WORK_NAME = "wallet_watch"
        const val LEGACY_WORK_NAME = "incoming_money"
        const val BASELINE_WORK_NAME = "wallet_watch_baseline"
        const val BASELINE_DELAY_SECONDS = 10L
        const val INTERVAL_MINUTES = 15L
    }
}
