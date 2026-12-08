package app.gallium.wallet.core.data

import androidx.core.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs a write to the wallet's local files (contacts, bills, scheduled transfers) from a screen. A full disk or a
 * Keystore hiccup gives null instead of crashing the app; the screen then simply stays as it was.
 */
inline fun <T> savingOrNull(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/**
 * Largest encrypted file a wallet store reads (contacts, notes, bills, scheduled transfers, the history cache). Real
 * files are far smaller (the biggest, 100 bills of 50 people each, stays under 1 MiB): anything above is damage, and
 * is refused before it is decrypted or held in memory whole.
 */
internal const val MAX_STORE_FILE_BYTES = 2 * 1024 * 1024

/** The whole file, or an [IOException] when it is bigger than [max] bytes. */
internal fun AtomicFile.readBounded(max: Int = MAX_STORE_FILE_BYTES): ByteArray = openRead().use { input ->
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (out.size() + read > max) throw IOException("Stored file is too large")
        out.write(buffer, 0, read)
    }
    out.toByteArray()
}
