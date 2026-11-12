package app.gallium.wallet.core.data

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
