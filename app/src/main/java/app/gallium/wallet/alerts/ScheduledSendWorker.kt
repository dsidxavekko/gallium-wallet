package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ScheduledTransfers
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** Runs at the scheduled time and shows "time to send". It only reminds: nothing is signed or sent here. */
class ScheduledSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        // Prefixed: every worker's entry point lives in the same Hilt component, where names must be unique.
        fun scheduledTransfers(): ScheduledTransfers
        fun scheduledNotifier(): ScheduledSendNotifier
        fun scheduledNetwork(): ArcNetwork
        fun scheduledProfile(): ActiveProfile
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        // The decoy wallet is open: show nothing, and keep the real wallet's reminder for a later try. When the real
        // wallet opens again, ScheduledSendScheduler runs it at once instead of waiting out the back-off.
        if (deps.scheduledProfile().isDecoy) return Result.retry()
        // Cancelled or already sent since this run was queued.
        val transfer = deps.scheduledTransfers().get(id) ?: return Result.success()
        // A transfer made on the other network can't be sent from this one. The reminder is kept (retried with a
        // back-off) rather than used up; switching back restarts the app, and ScheduledSendScheduler then runs it at once.
        if (transfer.chainId != deps.scheduledNetwork().chainId) return Result.retry()
        // Notifications are off or the channel is muted: keep the reminder rather than use it up unseen.
        if (!deps.scheduledNotifier().show(transfer)) return Result.retry()
        return Result.success()
    }

    companion object {
        const val KEY_ID = "id"
    }
}
