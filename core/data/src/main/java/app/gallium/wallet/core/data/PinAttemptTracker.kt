package app.gallium.wallet.core.data

import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * The wrong-PIN counter. A right PIN starts it over.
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
     * Runs one PIN try. [open] returns what the PIN opens (or null if it opens nothing) and [use] works with it. The try
     * is counted as wrong before the slow check, so killing the process mid-check gives no free guess; a right PIN
     * clears the count, also when [use] fails: that says nothing about the PIN.
     *
     * The exceptions are a [WalletUnreadableException] (the storage can't be opened with any PIN) and a
     * [PinNotCheckedException] (it failed before the PIN was looked at, and its cause is thrown on) from [open]: the try
     * says nothing about the PIN, so the count goes back to what it was.
     */
    @Synchronized
    fun <K, T> attempt(open: () -> K?, use: (K) -> T): PinCheck<T> {
        val attempts = read()
        val time = now()
        val wait = PinAttemptPolicy.remainingLockout(attempts, time)
        if (wait > 0) return PinCheck.LockedOut(wait)

        val next = PinAttemptPolicy.afterFailure(attempts, time)
        write(next)

        val opened = try {
            open()
        } catch (e: WalletUnreadableException) {
            write(attempts)
            throw e
        } catch (e: PinNotCheckedException) {
            write(attempts)
            throw e.cause
        }
        if (opened == null) {
            val nextWait = PinAttemptPolicy.remainingLockout(next, time)
            return if (nextWait > 0) PinCheck.LockedOut(nextWait) else PinCheck.Wrong(PinAttemptPolicy.freeAttemptsLeft(next))
        }
        try {
            return PinCheck.Ok(use(opened))
        } finally {
            clear()
        }
    }

    /**
     * Forgets all earlier wrong tries: the wallet was opened (its PIN or a biometric check). A failed write only leaves
     * the tries counted, and must not stop the wallet from opening.
     */
    @Synchronized
    fun clear() {
        try {
            write(PinAttempts())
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
                require(input.readByte().toInt() == FORMAT_VERSION) { "Unknown attempts format" }
                val failures = input.readInt()
                val last = DeviceTime(input.readLong(), input.readLong(), input.readInt())
                require(failures >= 0) { "Negative failure count" }
                PinAttempts(failures, last.takeIf { failures > 0 })
            }
        } catch (_: Exception) {
            PinAttempts()
        }
    }

    private fun write(attempts: PinAttempts) {
        val last = attempts.lastFailure ?: DeviceTime(0, 0, 0)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(FORMAT_VERSION)
            out.writeInt(attempts.failures)
            out.writeLong(last.wallMillis)
            out.writeLong(last.elapsedMillis)
            out.writeInt(last.bootCount)
        }
        file.writeBytes(bytes.toByteArray())
    }

    private companion object {
        const val FORMAT_VERSION = 2
    }
}

/** Something failed before the PIN was looked at (storage, Keystore): the try is not held against anyone. */
internal class PinNotCheckedException(override val cause: Exception) : Exception(cause)

/** Where the wrong-PIN counter is kept: one small file, replaced as a whole. */
internal interface AttemptsFile {
    fun exists(): Boolean
    fun readBytes(): ByteArray
    fun writeBytes(bytes: ByteArray)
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
}
