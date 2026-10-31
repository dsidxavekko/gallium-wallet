package app.gallium.wallet.core.chain

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Minimal JSON-RPC 2.0 over HTTPS. Nothing is logged: requests contain the user's address. */
class JsonRpcClient(private val http: OkHttpClient, private val url: String) {

    private val ids = AtomicLong()

    suspend fun call(method: String, params: JsonArray): JsonElement {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ids.incrementAndGet())
            put("method", method)
            put("params", params)
        }
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        val text = http.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw ChainException("HTTP ${response.code} for $method")
            response.body.string()
        }
        return parseResult(method, text)
    }

    private fun parseResult(method: String, text: String): JsonElement {
        val reply: JsonObject = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: SerializationException) {
            throw ChainException("Malformed reply to $method", e)
        } catch (e: IllegalArgumentException) {
            throw ChainException("Malformed reply to $method", e)
        }
        reply["error"]?.takeIf { it != JsonNull }?.let { error ->
            val message = runCatching { error.jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            throw ChainException("RPC error in $method: ${message ?: "unknown"}", rejectedByNode = true)
        }
        return reply["result"] ?: throw ChainException("No result in reply to $method")
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, r, _ -> r.close() }
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(ChainException("Network error", e))
            }
        })
    }

    private companion object {
        val JSON_TYPE = "application/json".toMediaType()
    }
}
