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
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import app.gallium.wallet.core.data.backgroundScope
import kotlinx.coroutines.Dispatchers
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
            transfers.awaitLoaded()
            var known: Set<String>? = null
            var seenProfile = profile.current
            transfers.transfers.collect { list ->
                // The decoy wallet's list is another one: reacting to it would cancel the real wallet's reminders.
                if (profile.isDecoy) {
                    seenProfile = profile.current
                    return@collect
                }
                // Back from the decoy wallet: the list is empty for a moment while the real one is read again. That is
                // not "everything was cancelled", so nothing is dropped; the next look starts from scratch.
                if (profile.current != seenProfile) {
                    seenProfile = profile.current
                    known = null
                    return@collect
                }
                val work = WorkManager.getInstance(context)
                val now = System.currentTimeMillis()
                // First look after a start or after the decoy wallet: reminders held back meanwhile run now.
                if (known == null) ScheduledSendPlan.due(list, now, network.chainId).forEach { runNowIfWaiting(work, it) }
                val step = ScheduledSendPlan.next(known, list, now)
                step.enqueue.forEach { enqueue(work, it, now) }
                // Cancelled or sent: its reminder must not fire.
                step.cancel.forEach { work.cancelUniqueWork(workName(it)) }
                known = list.map { it.id }.toSet()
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
