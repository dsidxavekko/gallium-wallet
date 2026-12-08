package app.gallium.wallet.core.chain

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/** Runs an OkHttp call without blocking a thread; cancelling the coroutine cancels the request. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, r, _ -> r.close() }
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(ChainException("Network error", e))
        }
    })
}

/** Largest reply any server may send us: a hostile or broken one can't fill the phone's memory. */
internal const val MAX_REPLY_BYTES = 8L * 1024 * 1024

/**
 * Largest reply of the server's small endpoints (address check, notice, explanation, reports): a short summary, never
 * a list, so a broken or hostile reply is refused long before it can take much memory.
 */
internal const val MAX_SUMMARY_REPLY_BYTES = 256L * 1024

/** The body as text, refusing anything longer than [maxBytes] before it is all in memory. */
internal fun Response.boundedString(maxBytes: Long = MAX_REPLY_BYTES): String {
    val source = body.source()
    if (!source.request(maxBytes + 1)) return source.readUtf8()
    throw ChainException("Reply is too large")
}

/**
 * Runs the call and reads the reply with [read]. A connection that breaks while the body is being read
 * (reset, read timeout) becomes a [ChainException] too, so callers only ever have to catch that.
 */
internal suspend fun <T> Call.awaitAndRead(read: (Response) -> T): T = await().use { response ->
    try {
        read(response)
    } catch (e: ChainException) {
        throw e
    } catch (e: IOException) {
        throw ChainException("Network error", e)
    }
}
