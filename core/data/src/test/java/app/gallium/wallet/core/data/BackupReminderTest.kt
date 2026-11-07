package app.gallium.wallet.core.data

import app.gallium.wallet.core.data.BackupReminder.DAY_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupReminderTest {

    private val start = 1_000_000_000_000L

    @Test
    fun withoutAWalletClockThereIsNothingToAsk() {
        assertFalse(BackupReminder.isDue(BackupCheckState(), now = start + 1000 * DAY_MS))
    }

    @Test
    fun theFirstAskComesTwoWeeksAfterTheClockStarted() {
        val state = BackupCheckState(startedAt = start)
        assertFalse(BackupReminder.isDue(state, start + 14 * DAY_MS - 1))
        assertTrue(BackupReminder.isDue(state, start + 14 * DAY_MS))
    }

    @Test
    fun aSuccessfulCheckPostponesTheNextAskByThreeMonths() {
        val checked = start + 20 * DAY_MS
        val state = BackupCheckState(startedAt = start, checkedAt = checked)
        assertFalse(BackupReminder.isDue(state, checked + 89 * DAY_MS))
        assertTrue(BackupReminder.isDue(state, checked + 90 * DAY_MS))
    }

    @Test
    fun laterKeepsQuietForAWeek() {
        val now = start + 30 * DAY_MS
        val state = BackupCheckState(startedAt = start, snoozedUntil = BackupReminder.snoozeUntil(now))
        assertFalse(BackupReminder.isDue(state, now))
        assertFalse(BackupReminder.isDue(state, now + 7 * DAY_MS - 1))
        assertTrue(BackupReminder.isDue(state, now + 7 * DAY_MS))
    }

    @Test
    fun anOldSnoozeDoesNotHoldBackLaterReminders() {
        val checked = start + 20 * DAY_MS
        val state = BackupCheckState(startedAt = start, checkedAt = checked, snoozedUntil = start + 10 * DAY_MS)
        assertTrue(BackupReminder.isDue(state, checked + 90 * DAY_MS))
    }

    @Test
    fun snoozeIsSevenDays() {
        assertEquals(start + 7 * DAY_MS, BackupReminder.snoozeUntil(start))
    }
}
