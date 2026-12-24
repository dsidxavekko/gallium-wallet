package app.gallium.wallet.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PinAttemptTrackerTest {

    private class MemoryFile : AttemptsFile {
        var bytes: ByteArray? = null
        var writes = 0
        override fun exists() = bytes != null
        override fun readBytes() = checkNotNull(bytes)
        override fun writeBytes(bytes: ByteArray) {
            this.bytes = bytes
            writes++
        }
        override fun delete() {
            bytes = null
        }
    }

    private val file = MemoryFile()
    private var time = DeviceTime(wallMillis = 1_000_000, elapsedMillis = 1_000, bootCount = 1)
    private fun tracker() = PinAttemptTracker(file) { time }

    /** A try whose PIN opens nothing. */
    private fun PinAttemptTracker.wrong() = attempt<Unit, Unit>(open = { null }, use = { })

    private fun PinAttemptTracker.right() = attempt(open = { "key" }, use = { it })

    /** A right PIN that does not open the real wallet. */
    private fun PinAttemptTracker.otherRight() = attempt(open = { "key" }, use = { it }, isReal = { false })

    /** Waits until whatever pause there is has run out. */
    private fun waitOutThePause() {
        time = time.copy(elapsedMillis = time.elapsedMillis + 3_600_000)
    }

    @Test
    fun aWrongTryIsCountedAndReportsTriesLeft() {
        val tracker = tracker()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), tracker.wrong())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 3), tracker.wrong())
    }

    @Test
    fun theFailureIsOnDiskBeforeThePinIsChecked() {
        var countedDuringOpen = false
        tracker().attempt<Unit, Unit>(
            open = {
                // The process could be killed right here: the try must already count.
                countedDuringOpen = file.exists()
                null
            },
            use = { },
        )
        assertTrue(countedDuringOpen)
    }

    @Test
    fun aRightPinClearsTheCount() {
        val tracker = tracker()
        repeat(3) { tracker.wrong() }
        assertEquals(PinCheck.Ok("key"), tracker.right())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), tracker.wrong())
    }

    @Test
    fun fiveWrongTriesLockOutEvenTheRightPin() {
        val tracker = tracker()
        repeat(4) { tracker.wrong() }
        assertEquals(PinCheck.LockedOut(30_000), tracker.wrong())
        var opened = false
        val locked = tracker.attempt(open = { opened = true; "key" }, use = { it })
        assertEquals(PinCheck.LockedOut(30_000), locked)
        assertFalse("The PIN must not even be checked during a pause", opened)
        assertEquals(30_000L, tracker.remainingLockout())
    }

    @Test
    fun theLockoutRunsDownAndSurvivesANewTracker() {
        repeat(5) { tracker().wrong() }
        time = time.copy(elapsedMillis = time.elapsedMillis + 10_000)
        assertEquals(20_000L, tracker().remainingLockout())
        time = time.copy(elapsedMillis = time.elapsedMillis + 20_000)
        assertEquals(0L, tracker().remainingLockout())
        assertEquals(PinCheck.Ok("key"), tracker().right())
    }

    @Test
    fun aThrowingOpenOrUseLeavesTheFailureCounted() {
        val tracker = tracker()
        try {
            tracker.attempt<Unit, Unit>(open = { throw IllegalStateException("keystore") }, use = { })
            fail()
        } catch (_: IllegalStateException) {
        }
        try {
            tracker.attempt(open = { "key" }, use = { throw IllegalStateException("disk") })
            fail()
        } catch (_: IllegalStateException) {
        }
        assertTrue(file.exists())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 2), tracker.wrong())
    }

    @Test
    fun twoCallersShareOneCounter() {
        val first = tracker()
        val second = tracker()
        first.wrong()
        second.wrong()
        first.wrong()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 1), second.wrong())
        assertEquals(PinCheck.LockedOut(30_000), first.wrong())
        assertEquals(30_000L, second.remainingLockout())
    }

    @Test
    fun clearForgetsEarlierTries() {
        val tracker = tracker()
        repeat(3) { tracker.wrong() }
        tracker.clear()
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), tracker.wrong())
    }

    @Test
    fun aDamagedCounterFileGivesFreshTriesInsteadOfFailingEveryPin() {
        file.bytes = byteArrayOf(0x02, 0x00)
        assertEquals(0L, tracker().remainingLockout())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), tracker().wrong())
        file.bytes = byteArrayOf(0x7f)
        assertEquals(PinCheck.Ok("key"), tracker().right())
    }

    @Test
    fun anUnreadableWalletIsNotCountedAsAWrongPin() {
        val tracker = tracker()
        repeat(2) { tracker.wrong() }
        repeat(3) {
            try {
                tracker.attempt<Unit, Unit>(open = { throw WalletUnreadableException() }, use = { })
                fail()
            } catch (_: WalletUnreadableException) {
            }
        }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 2), tracker.wrong())
    }

    @Test
    fun anUnreadableWalletOnAFreshCounterLeavesNoCount() {
        try {
            tracker().attempt<Unit, Unit>(open = { throw WalletUnreadableException() }, use = { })
            fail()
        } catch (_: WalletUnreadableException) {
        }
        assertFalse(file.exists())
    }

    @Test
    fun aPinThatDoesNotOpenTheRealWalletStartsTheFreeTriesOver() {
        val tracker = tracker()
        repeat(4) { tracker.wrong() }
        assertEquals(PinCheck.Ok("key"), tracker.otherRight())
        assertEquals(0L, tracker.remainingLockout())
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4), tracker.wrong())
    }

    @Test
    fun aPinThatDoesNotOpenTheRealWalletGivesNoUnlimitedGuesses() {
        val tracker = tracker()
        // 19 wrong tries, the count in a row started over every time before it would pause.
        repeat(4) {
            repeat(4) { tracker.wrong() }
            tracker.otherRight()
        }
        repeat(3) { tracker.wrong() }
        assertEquals(PinCheck.LockedOut(30_000), tracker.wrong())
        waitOutThePause()
        assertEquals(PinCheck.Ok("key"), tracker.otherRight())
        // The right PIN just typed starts no new pause, but the next wrong one does, and a longer one.
        assertEquals(0L, tracker.remainingLockout())
        assertEquals(PinCheck.LockedOut(60_000), tracker.wrong())
    }

    @Test
    fun openingTheRealWalletForgetsTheTotal() {
        val tracker = tracker()
        repeat(4) {
            repeat(4) { tracker.wrong() }
            tracker.otherRight()
        }
        assertEquals(PinCheck.Ok("key"), tracker.right())
        repeat(4) { assertEquals(PinCheck.Wrong(freeAttemptsLeft = 4 - it), tracker.wrong()) }
    }

    @Test
    fun theFileStaysAfterEitherKindOfRightPin() {
        val tracker = tracker()
        tracker.right()
        val afterReal = checkNotNull(file.bytes).size
        tracker.wrong()
        tracker.otherRight()
        assertEquals(afterReal, checkNotNull(file.bytes).size)
        tracker.clear()
        assertEquals(afterReal, checkNotNull(file.bytes).size)
    }

    @Test
    fun aCounterWrittenWithoutATotalKeepsItsCount() {
        val old = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(old).use {
            it.writeByte(2)
            it.writeInt(5)
            it.writeLong(time.wallMillis)
            it.writeLong(time.elapsedMillis)
            it.writeInt(time.bootCount)
        }
        file.bytes = old.toByteArray()
        assertEquals(30_000L, tracker().remainingLockout())
    }

    @Test
    fun aFailureBeforeThePinIsLookedAtIsNotCounted() {
        val tracker = tracker()
        repeat(2) { tracker.wrong() }
        repeat(3) {
            try {
                tracker.attempt<Unit, Unit>(open = { throw PinNotCheckedException(java.io.IOException("disk")) }, use = { })
                fail()
            } catch (_: java.io.IOException) {
            }
        }
        assertEquals(PinCheck.Wrong(freeAttemptsLeft = 2), tracker.wrong())
    }

    /** A write waits for the disk, so one more or one less of them would show in the unlock time. */
    @Test
    fun everyOutcomeWritesTheCounterEquallyOften() {
        fun writesOf(tryPin: PinAttemptTracker.() -> Unit): Int {
            val before = file.writes
            tracker().tryPin()
            return file.writes - before
        }
        val wrong = writesOf { wrong() }
        assertEquals(wrong, writesOf { right() })
        assertEquals(wrong, writesOf { otherRight() })
    }
}
