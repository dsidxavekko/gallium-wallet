package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.Delivery
import app.gallium.wallet.core.data.SplitBillChecker
import app.gallium.wallet.core.data.WalletWatcher
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first

/**
 * One background look at the wallet: tells the person if money arrived, or if something happened that they
 * may not have done, since the last look. Each kind of alert only fires while its own switch is on.
 */
class WalletWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun watcher(): WalletWatcher
        fun incomingNotifier(): IncomingMoneyNotifier
        fun suspiciousNotifier(): SuspiciousActivityNotifier
        fun settings(): AppSettings
        fun billChecker(): SplitBillChecker
        fun billNotifier(): BillPaidNotifier
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        val incoming = deps.settings().incomingAlerts.first()
        val suspicious = deps.settings().suspiciousAlerts.first()
        // Both switches were turned off after this run was queued.
        if (!incoming && !suspicious) return Result.success()
        return try {
            deps.watcher().check(incoming, suspicious) { report ->
                Delivery(
                    received = deps.incomingNotifier().show(report.received),
                    suspicious = deps.suspiciousNotifier().show(report.suspicious),
                )
            }
            if (incoming) tellAboutPaidBills(deps)
            Result.success()
        } catch (_: ChainException) {
            // Offline or the node is busy: the memory stays as it was, so the next run still sees the change.
            Result.success()
        }
    }

    /** Only asks the explorer while somebody still owes a share. A share is ticked off once, so it is told once. */
    private suspend fun tellAboutPaidBills(deps: Dependencies) {
        val paid = deps.billChecker().check()
        if (paid > 0) deps.billNotifier().show()
    }
}
