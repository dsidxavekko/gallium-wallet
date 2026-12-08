package app.gallium.wallet.core.chain

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * A few plain sentences about what one past transaction did, from the Gallium server's `POST /v1/explain-call`.
 * What leaves the phone is the transaction's hash and the chain ID; the hash is public, but it ties the request to
 * the wallet's own transaction.
 */
interface CallExplainApi {
    val isAvailable: Boolean

    /** Throws [ChainException] when the server can't be reached or has nothing fit to show. */
    suspend fun explain(hash: String, chainId: Long): String
}

object UnavailableCallExplainApi : CallExplainApi {
    override val isAvailable: Boolean = false

    override suspend fun explain(hash: String, chainId: Long): String = throw ChainException("No server configured")
}

class ServerCallExplainApi(http: OkHttpClient, private val baseUrl: String) : CallExplainApi {
    // A language model may answer: give it a little longer than the address check.
    private val http = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build()

    override val isAvailable: Boolean = true

    override suspend fun explain(hash: String, chainId: Long): String {
        if (!HASH.matches(hash)) throw ChainException("Not a transaction hash")
        val body = buildJsonObject {
            put("hash", hash)
            put("chainId", chainId)
        }.toString().toRequestBody(JSON)
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/v1/explain-call").post(body).build()
        val text = http.newCall(request).awaitAndRead { response ->
            if (!response.isSuccessful) throw ChainException("Explain HTTP ${response.code}")
            response.boundedString(MAX_SUMMARY_REPLY_BYTES)
        }
        return parse(text)
    }

    internal companion object {
        private val JSON = "application/json".toMediaType()
        private val HASH = Regex("^0x[0-9a-fA-F]{64}$")
        private const val SUMMARY_LENGTH = 400

        fun parse(text: String): String {
            val json = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (e: SerializationException) {
                throw ChainException("Malformed explanation", e)
            } ?: throw ChainException("Malformed explanation")
            return ForeignText.clean((json["summary"] as? JsonPrimitive)?.contentOrNull, SUMMARY_LENGTH)
                ?: throw ChainException("Explanation not fit to show")
        }
    }
}
