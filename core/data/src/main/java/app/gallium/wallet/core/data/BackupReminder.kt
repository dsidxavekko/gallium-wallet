package app.gallium.wallet.core.data

/**
 * When the person last proved they still have their recovery phrase, and when to ask again.
 * All times are epoch milliseconds; null means "never".
 */
data class BackupCheckState(
    /** When the clock started: first time the app ran with a wallet. */
    val startedAt: Long? = null,
    /** Last successful check of the phrase. */
    val checkedAt: Long? = null,
    /** "Later" was tapped: stay quiet until then. */
    val snoozedUntil: Long? = null,
    /** Last time a locked copy of the phrase was saved to Google Drive; null = never. */
    val cloudBackedUpAt: Long? = null,
) {
    /** Home offers the Drive backup next to the phrase check until one exists. */
    val offerCloudBackup: Boolean get() = cloudBackedUpAt == null
}

/**
 * Decides when Home gently asks "do you still have your phrase?". A lost phrase is the most common way
 * to lose money in a self-custody wallet, and nothing else in the app would ever notice.
 */
object BackupReminder {
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** First ask: long enough not to nag a new person, short enough that the paper is still around. */
    const val FIRST_AFTER_DAYS = 14L

    /** After a successful check. */
    const val REPEAT_AFTER_DAYS = 90L

    /** After "Later". */
    const val SNOOZE_DAYS = 7L

    fun isDue(state: BackupCheckState, now: Long): Boolean {
        val checkedAt = state.checkedAt
        val dueAt = if (checkedAt != null) {
            checkedAt + REPEAT_AFTER_DAYS * DAY_MS
        } else {
            // The clock hasn't started yet (no wallet seen): nothing to ask about.
            (state.startedAt ?: return false) + FIRST_AFTER_DAYS * DAY_MS
        }
        val snoozedUntil = state.snoozedUntil ?: 0L
        return now >= dueAt && now >= snoozedUntil
    }

    fun snoozeUntil(now: Long): Long = now + SNOOZE_DAYS * DAY_MS
}
