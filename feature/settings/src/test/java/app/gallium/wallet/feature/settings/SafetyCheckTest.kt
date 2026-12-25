package app.gallium.wallet.feature.settings

import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.BackupReminder
import org.junit.Assert.assertEquals
import org.junit.Test

class SafetyCheckTest {
    private val now = 1_000L * BackupReminder.DAY_MS
    private val facts = SafetyFacts(screenLock = true, backup = BackupCheckState(checkedAt = now, cloudBackedUpAt = 1), fingerprint = true, alerts = true, permissions = SafetyStatus.Good)

    private fun of(facts: SafetyFacts) = SafetyCheck.items(facts, now).toMap()

    @Test fun everythingInOrder() = assertEquals(setOf(SafetyStatus.Good), of(facts).values.toSet())

    @Test
    fun eachThingMissingIsSaid() {
        assertEquals(SafetyStatus.Attention, of(facts.copy(screenLock = false))[SafetyItem.ScreenLock])
        assertEquals(SafetyStatus.Attention, of(facts.copy(backup = BackupCheckState()))[SafetyItem.PhraseCheck])
        assertEquals(SafetyStatus.Attention, of(facts.copy(backup = BackupCheckState()))[SafetyItem.DriveCopy])
        assertEquals(SafetyStatus.Attention, of(facts.copy(fingerprint = false))[SafetyItem.Fingerprint])
        assertEquals(SafetyStatus.Attention, of(facts.copy(alerts = false))[SafetyItem.Alerts])
    }

    @Test
    fun anOldPhraseCheckCountsAsLongAsHomeStaysQuiet() {
        val limit = BackupReminder.REPEAT_AFTER_DAYS * BackupReminder.DAY_MS
        assertEquals(SafetyStatus.Good, of(facts.copy(backup = BackupCheckState(checkedAt = now - limit + 1)))[SafetyItem.PhraseCheck])
        assertEquals(SafetyStatus.Attention, of(facts.copy(backup = BackupCheckState(checkedAt = now - limit)))[SafetyItem.PhraseCheck])
    }

    /** The decoy wallet, on a network without history: nothing it doesn't have is mentioned. */
    @Test
    fun whatDoesNotApplyIsNotListed() =
        assertEquals(setOf(SafetyItem.ScreenLock), of(SafetyFacts(true, null, null, null, null)).keys)
}
