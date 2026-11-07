package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.IncomingMoneyWatcher
import app.gallium.wallet.core.data.IncomingStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps the background check running exactly while the switch in Settings is on. Android's shortest
 * repeat for background work is 15 minutes, so alerts can be that late.
 */
@Singleton
class IncomingAlertScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
    private val store: IncomingStore,
    private val watcher: IncomingMoneyWatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        scope.launch {
            settings.incomingAlerts.distinctUntilChanged().collect { enabled ->
                val work = WorkManager.getInstance(context)
                if (enabled) {
                    val request = PeriodicWorkRequestBuilder<IncomingMoneyWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .build()
                    work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
                } else {
                    work.cancelUniqueWork(WORK_NAME)
                    // Balances remembered from before would announce old money if alerts are turned on again later.
                    store.clear()
                }
            }
        }
    }

    /** The person opened or left the app: changes up to now are theirs, not news. */
    fun appUsed() {
        scope.launch { watcher.markAppUsed() }
    }

    private companion object {
        const val WORK_NAME = "incoming_money"
        const val INTERVAL_MINUTES = 15L
    }
}
