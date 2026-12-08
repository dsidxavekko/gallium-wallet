package app.gallium.wallet.alerts

import app.gallium.wallet.core.data.ScheduledTransfer

/**
 * What to queue and what to drop when the list of scheduled transfers changes. Pure, so the rule that keeps a reminder
 * from firing twice can be tested without WorkManager.
 */
internal object ScheduledSendPlan {

    /** [enqueue]: reminders to queue. [cancel]: ids whose queued reminder must not fire any more. */
    data class Step(val enqueue: List<ScheduledTransfer>, val cancel: Set<String>)

    /**
     * [known] is the set of ids seen last time, or null on the first look after the app starts.
     *
     * - New ids are queued.
     * - On the first look only transfers that are still in the future are queued (a no-op if already queued): a transfer
     *   that is already due has had its reminder, and queueing it again would announce it twice.
     * - Ids that disappeared (cancelled or sent) are cancelled.
     */
    fun next(known: Set<String>?, current: List<ScheduledTransfer>, now: Long): Step {
        val enqueue = current.filter { if (known == null) it.at > now else it.id !in known }
        val cancel = known?.minus(current.map { it.id }.toSet()).orEmpty()
        return Step(enqueue, cancel)
    }

    /**
     * Transfers of [chainId] whose time has come. Their reminder may be waiting out a back-off (it was due while the
     * decoy wallet was open, or while the app was on the other network); once the real wallet on the right network is
     * open again, those waiting ones are run at once.
     */
    fun due(current: List<ScheduledTransfer>, now: Long, chainId: Long): List<ScheduledTransfer> =
        current.filter { it.at <= now && it.chainId == chainId }
}
