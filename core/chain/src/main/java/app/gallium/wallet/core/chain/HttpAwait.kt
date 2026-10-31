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
