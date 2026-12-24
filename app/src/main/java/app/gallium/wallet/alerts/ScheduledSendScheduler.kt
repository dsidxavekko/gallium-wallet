package app.gallium.wallet.alerts

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.BackoffPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.WalletProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import app.gallium.wallet.core.data.backgroundScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps one reminder queued for each scheduled transfer: queues it when it is added, drops it when the transfer is
 * cancelled or sent. WorkManager keeps queued reminders across restarts and reboots. Android decides the exact moment,
 * so a reminder can be a few minutes late (battery saver, Doze), which the schedule screens say plainly.
 */
@Singleton
class ScheduledSendScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transfers: ScheduledTransfers,
    private val profile: ActiveProfile,
    private val network: ArcNetwork,
) {
    private val scope = backgroundScope(Dispatchers.Default)

    fun start() {
        scope.launch {
            followScheduled(profile.flow, transfers) { known, list ->
                val work = WorkManager.getInstance(context)
                val now = System.currentTimeMillis()
                // First look after a start or after the decoy wallet: reminders held back meanwhile run now.
                if (known == null) ScheduledSendPlan.due(list, now, network.chainId).forEach { runNowIfWaiting(work, it) }
                val step = ScheduledSendPlan.next(known, list, now)
                step.enqueue.forEach { enqueue(work, it, now) }
                // Cancelled or sent: its reminder must not fire.
                step.cancel.forEach { work.cancelUniqueWork(workName(it)) }
            }
        }
    }

    private fun enqueue(work: WorkManager, transfer: ScheduledTransfer, now: Long) {
        val request = OneTimeWorkRequestBuilder<ScheduledSendWorker>()
            .setInitialDelay((transfer.at - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(ScheduledSendWorker.KEY_ID to transfer.id))
            // Used while the app is on the other network, the decoy is open, or notifications are off (see ScheduledSendWorker).
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        work.enqueueUniqueWork(workName(transfer.id), ExistingWorkPolicy.KEEP, request)
    }

    /**
     * A reminder that already ran and was told to try again (the decoy was open, or the other network) waits out a
     * back-off of up to hours. Replacing it runs it at once. One that has not run yet, or has finished, is left alone:
     * a finished one was shown, and queueing it again would show it twice.
     */
    private suspend fun runNowIfWaiting(work: WorkManager, transfer: ScheduledTransfer) {
        val name = workName(transfer.id)
        val waiting = work.getWorkInfosForUniqueWorkFlow(name).first()
            .any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }
        if (!waiting) return
        val request = OneTimeWorkRequestBuilder<ScheduledSendWorker>()
            .setInputData(workDataOf(ScheduledSendWorker.KEY_ID to transfer.id))
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        work.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    private fun workName(id: String) = "scheduled_send_$id"

    private companion object {
        const val RETRY_MINUTES = 30L
    }
}

/**
 * Calls [onList] with the real wallet's scheduled transfers, now and on every change, until cancelled. `known` holds
 * the ids of the call before, or null on the first look, which is also the first one after the decoy wallet was open.
 *
 * The decoy's list is another one: reacting to it would cancel the real wallet's reminders. Every value is taken only
 * after the store has read the open wallet's file, so the moment it is empty between two wallets never looks like
 * "everything was cancelled".
 */
internal suspend fun followScheduled(
    profile: StateFlow<WalletProfile>,
    transfers: ScheduledTransfers,
    onList: suspend (known: Set<String>?, list: List<ScheduledTransfer>) -> Unit,
) {
    profile.collectLatest { open ->
        if (open != WalletProfile.REAL) return@collectLatest
        transfers.awaitLoaded()
        var known: Set<String>? = null
        transfers.transfers.collect {
            transfers.awaitLoaded()
            if (profile.value != WalletProfile.REAL) return@collect
            val list = transfers.transfers.value
            onList(known, list)
            known = list.map { it.id }.toSet()
        }
    }
}
