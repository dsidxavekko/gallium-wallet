package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.IncomingMoneyWatcher
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first

/** One background look at the wallet: tells the person if money arrived since the last one. */
class IncomingMoneyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun watcher(): IncomingMoneyWatcher
        fun notifier(): IncomingMoneyNotifier
        fun settings(): AppSettings
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        // The switch was turned off after this run was queued.
        if (!deps.settings().incomingAlerts.first()) return Result.success()
        return try {
            deps.notifier().show(deps.watcher().check())
            Result.success()
        } catch (_: ChainException) {
            // Offline or the node is busy: the balances stay as they were, so the next run still sees the change.
            Result.success()
        }
    }
}
