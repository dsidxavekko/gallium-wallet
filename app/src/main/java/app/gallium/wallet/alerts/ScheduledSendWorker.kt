package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException

/** Runs at the scheduled time and shows "time to send". It only reminds: nothing is signed or sent here. */
class ScheduledSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        // Prefixed: every worker's entry point lives in the same Hilt component, where names must be unique.
        fun scheduledTransfers(): ScheduledTransfers
        fun scheduledNotifier(): ScheduledSendNotifier
        fun scheduledNetwork(): ArcNetwork
        fun scheduledVault(): SeedVault
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        val done = remind(
            id = id,
            transfers = deps.scheduledTransfers(),
            chainId = deps.scheduledNetwork().chainId,
            hasWallet = deps.scheduledVault()::hasWallet,
            show = deps.scheduledNotifier()::show,
        )
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        const val KEY_ID = "id"
    }
}

/**
 * Shows the reminder for transfer [id]. True when there is nothing left to do (shown, or the transfer is gone); false
 * to try again later, with the reminder kept.
 */
internal suspend fun remind(
    id: String,
    transfers: ScheduledTransfers,
    chainId: Long,
    hasWallet: () -> Boolean,
    show: (ScheduledTransfer) -> Boolean,
): Boolean {
    // The wallet of an earlier version still has to be restored: keep the reminder until Send can open.
    if (!hasWallet()) return false
    val transfer = try {
        transfers.get(id)
    } catch (_: IOException) {
        // A file that can't be read is not a cancelled transfer.
        return false
    }
    // Cancelled or already sent since this run was queued.
    if (transfer == null) return true
    // A transfer made on the other network can't be sent from this one. The reminder is kept (retried with a
    // back-off) rather than used up; switching back restarts the app, and ScheduledSendScheduler then runs it at once.
    if (transfer.chainId != chainId) return false
    // Notifications are off or the channel is muted: keep the reminder rather than use it up unseen.
    return show(transfer)
}
