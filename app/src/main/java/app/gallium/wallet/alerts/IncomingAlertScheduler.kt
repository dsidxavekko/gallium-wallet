package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.IncomingStore
import app.gallium.wallet.core.data.WalletWatcher
import app.gallium.wallet.core.data.WatchStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        scope.launch {
            combine(settings.incomingAlerts, settings.suspiciousAlerts) { incoming, suspicious -> incoming || suspicious }
                .distinctUntilChanged()
                .collect { enabled ->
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
        scope.launch { watcher.markAppUsed() }
    }

    private companion object {
        const val WORK_NAME = "wallet_watch"
        const val LEGACY_WORK_NAME = "incoming_money"
        const val INTERVAL_MINUTES = 15L
    }
}
