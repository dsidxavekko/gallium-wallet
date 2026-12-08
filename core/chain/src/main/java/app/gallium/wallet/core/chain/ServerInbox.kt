package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Why someone reports an address. Sent as a fixed word, never free text. */
enum class ReportReason(val wire: String) {
    /** Took money, or asked for it with a lie. */
    Scam("scam"),

    /** Sent tiny or zero amounts from an address that looks like a known one (address poisoning). */
    LookAlike("look_alike"),

    /** Pretends to be Circle, a person the reporter knows, or a service. */
    Impersonation("impersonation"),
}

/**
 * Messages from the person to the app's publisher, through the Gallium server: a report about a suspicious address
 * (reviewed by hand before it can turn anyone's check red) and free-text feedback. Nothing is sent in the background.
 */
interface InboxApi {
    val isAvailable: Boolean

    /** Sends the reported address, the chain ID and the reason. Throws [ChainException] on failure. */
    suspend fun reportAddress(address: EvmAddress, chainId: Long, reason: ReportReason)

    /**
     * Sends [text] (trimmed, 1–[FEEDBACK_MAX] characters) and the app's version name; nothing else.
     * Throws [ChainException] on failure, [IllegalArgumentException] for empty or too long text.
     */
    suspend fun sendFeedback(text: String, appVersion: String?)

    companion object {
        const val FEEDBACK_MAX = 1000
    }
}

object UnavailableInboxApi : InboxApi {
    override val isAvailable: Boolean = false

    override suspend fun reportAddress(address: EvmAddress, chainId: Long, reason: ReportReason) =
        throw ChainException("No server configured")

    override suspend fun sendFeedback(text: String, appVersion: String?) = throw ChainException("No server configured")
}

class ServerInboxApi(http: OkHttpClient, private val baseUrl: String) : InboxApi {
    private val http = http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()

    override val isAvailable: Boolean = true

    override suspend fun reportAddress(address: EvmAddress, chainId: Long, reason: ReportReason) = post(
        "/v1/report-address",
        buildJsonObject {
            put("address", address.checksummed)
            put("chainId", chainId)
            put("reason", reason.wire)
        }.toString(),
    )

    override suspend fun sendFeedback(text: String, appVersion: String?) {
        val clean = text.trim()
        require(clean.isNotEmpty() && clean.length <= InboxApi.FEEDBACK_MAX) { "Feedback must be 1 to ${InboxApi.FEEDBACK_MAX} characters" }
        post(
            "/v1/feedback",
            buildJsonObject {
                put("text", clean)
                appVersion?.takeIf { VERSION.matches(it) }?.let { put("appVersion", it) }
            }.toString(),
        )
    }

    private suspend fun post(path: String, json: String) {
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}$path").post(json.toRequestBody(JSON)).build()
        http.newCall(request).awaitAndRead { response ->
            if (!response.isSuccessful) throw ChainException("$path HTTP ${response.code}")
            response.boundedString(MAX_SUMMARY_REPLY_BYTES)
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val VERSION = Regex("[0-9][0-9A-Za-z.\\-]{0,30}")
    }
}
