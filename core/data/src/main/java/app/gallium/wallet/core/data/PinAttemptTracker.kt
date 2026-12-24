package app.gallium.wallet.core.data

import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * The wrong-PIN counter, shared by both wallets: a try that opens neither counts as one failure. A right PIN starts the
 * visible count over, but only opening the real wallet forgets the total ([PinAttempts.total]), so having a second PIN
 * gives nobody unlimited guesses. The file is written the same way whichever PIN it was and is never removed once made.
 * The counter is kept outside the Keystore: deleting it needs root, and root access defeats app-level limits anyway.
 */
internal class PinAttemptTracker(
    private val file: AttemptsFile,
    private val now: () -> DeviceTime,
) {
    constructor(file: AtomicFile, now: () -> DeviceTime) : this(AtomicAttemptsFile(file), now)

    @Synchronized
    fun remainingLockout(): Long = PinAttemptPolicy.remainingLockout(read(), now())

    /**
     * Runs one PIN try. [open] returns what the PIN opens (or null if it opens nothing), [use] works with it, and
     * [isReal] says whether what it opened is the real wallet. The try is counted as wrong before the slow check, so
     * killing the process mid-check gives no free guess; a right PIN clears the count once [use] has finished, a
     * failing [use] leaves it counted.
     *
     * The exceptions are a [WalletUnreadableException] (the storage can't be opened with any PIN) and a
     * [PinNotCheckedException] (it failed before the PIN was looked at, and its cause is thrown on) from [open]: the try
     * says nothing about the PIN, so the count goes back to what it was.
     */
    @Synchronized
    fun <K, T> attempt(open: () -> K?, use: (K) -> T, isReal: (K) -> Boolean = { true }): PinCheck<T> {
        val existed = file.exists()
        val attempts = read()
        val time = now()
        val wait = PinAttemptPolicy.remainingLockout(attempts, time)
        if (wait > 0) return PinCheck.LockedOut(wait)

        val next = PinAttemptPolicy.afterFailure(attempts, time)
        write(next)

        val opened = try {
            open()
        } catch (e: WalletUnreadableException) {
            if (existed) write(attempts) else file.delete()
            throw e
        } catch (e: PinNotCheckedException) {
            if (existed) write(attempts) else file.delete()
            throw e.cause
        }
        if (opened == null) {
            // Written once more although nothing changed: a right PIN writes the file twice as well, and a write is slow
            // enough (it waits for the disk) for its absence to tell the outcomes apart by time.
            save(next)
            val nextWait = PinAttemptPolicy.remainingLockout(next, time)
            return if (nextWait > 0) PinCheck.LockedOut(nextWait) else PinCheck.Wrong(PinAttemptPolicy.freeAttemptsLeft(next))
        }
        // Asked before [use], which may wipe what was opened.
        val real = isReal(opened)
        val result = use(opened)
        // The time of the last wrong try stays as it was: a pause it caused has run out, or we would not be here.
        if (real) clear() else save(attempts.copy(failures = 0))
        return PinCheck.Ok(result)
    }

    /** Forgets all earlier wrong tries: the real wallet was opened (its PIN or a biometric check). */
    @Synchronized
    fun clear() = save(PinAttempts())

    /** After a right PIN: a failed write only leaves the tries counted, and must not stop the wallet from opening. */
    private fun save(attempts: PinAttempts) {
        try {
            write(attempts)
        } catch (_: Exception) {
            // The counter stays as it was.
        }
    }

    /**
     * The saved count. A damaged or unreadable file counts as no earlier failures: losing the count only gives back the
     * free tries (and deleting the file needs root anyway), while throwing here would make every PIN entry fail and the
     * lock screen unusable.
     */
    private fun read(): PinAttempts {
        if (!file.exists()) return PinAttempts()
        return try {
            DataInputStream(ByteArrayInputStream(file.readBytes())).use { input ->
                val version = input.readByte().toInt()
                require(version == FORMAT_VERSION || version == FORMAT_VERSION_WITHOUT_TOTAL) { "Unknown attempts format" }
                val failures = input.readInt()
                val last = DeviceTime(input.readLong(), input.readLong(), input.readInt())
                val total = if (version == FORMAT_VERSION) input.readInt() else failures
                require(failures >= 0 && total >= 0) { "Negative failure count" }
                PinAttempts(failures, last.takeIf { failures > 0 || total > 0 }, total)
            }
        } catch (_: Exception) {
            PinAttempts()
        }
    }

    private fun write(attempts: PinAttempts) {
        // All zeros when there is nothing to count: the file stays the same size.
        val last = attempts.lastFailure ?: DeviceTime(0, 0, 0)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeInt(attempts.failures)
            out.writeLong(last.wallMillis)
            out.writeLong(last.elapsedMillis)
            out.writeInt(last.bootCount)
            out.writeInt(attempts.total)
        }
        file.writeBytes(bytes.toByteArray())
    }

    private companion object {
        const val FORMAT_VERSION = 3

        /** Written by earlier versions of the app: no total, so it is what was counted in a row. */
        const val FORMAT_VERSION_WITHOUT_TOTAL = 2
    }
}

/** Something failed before the PIN was looked at (storage, Keystore): the try is not held against anyone. */
internal class PinNotCheckedException(override val cause: Exception) : Exception(cause)

/** Where the wrong-PIN counter is kept: one small file, replaced as a whole. */
internal interface AttemptsFile {
    fun exists(): Boolean
    fun readBytes(): ByteArray
    fun writeBytes(bytes: ByteArray)
    fun delete()
}

private class AtomicAttemptsFile(private val file: AtomicFile) : AttemptsFile {
    override fun exists() = file.baseFile.exists()

    override fun readBytes(): ByteArray = file.readFully()

    override fun writeBytes(bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    override fun delete() = file.delete()
}
