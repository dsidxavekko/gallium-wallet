package app.gallium.wallet.core.chain

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** A message from the publisher for everyone, shown on Home. [warning] gets the amber card. */
data class PublisherMessage(val text: String, val warning: Boolean)

/** What the server says to every copy of the app: the newest released version, and an optional message. */
data class ServerNotice(val latestVersion: String?, val message: PublisherMessage?)

/** The Gallium server's `GET /v1/notice`. Nothing about the person is sent: the request is the same for everyone. */
interface NoticeApi {
    val isAvailable: Boolean

    /**
     * Throws [ChainException] when the server can't be reached or its answer makes no sense. [chainId] picks the
     * network whose health the message may be about (the server writes one on its own when that network has trouble).
     */
    suspend fun notice(chainId: Long? = null): ServerNotice
}

object UnavailableNoticeApi : NoticeApi {
    override val isAvailable: Boolean = false

    override suspend fun notice(chainId: Long?): ServerNotice = throw ChainException("No server configured")
}

class ServerNoticeApi(http: OkHttpClient, private val baseUrl: String) : NoticeApi {
    private val http = http.newBuilder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()

    override val isAvailable: Boolean = true

    override suspend fun notice(chainId: Long?): ServerNotice {
        val query = chainId?.let { "?chainId=$it" }.orEmpty()
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/v1/notice$query").get().build()
        val text = http.newCall(request).awaitAndRead { response ->
            if (!response.isSuccessful) throw ChainException("Notice HTTP ${response.code}")
            response.boundedString(MAX_SUMMARY_REPLY_BYTES)
        }
        return parse(text)
    }

    internal companion object {
        private const val MESSAGE_LENGTH = 200

        fun parse(text: String): ServerNotice {
            val json = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (e: SerializationException) {
                throw ChainException("Malformed notice", e)
            } ?: throw ChainException("Malformed notice")
            val version = (json["latestVersion"] as? JsonPrimitive)?.contentOrNull?.takeIf { AppVersion.parse(it) != null }
            val message = (json["message"] as? JsonObject)?.let { m ->
                // Even our own server's text is cleaned like anyone else's: no links, no hidden characters.
                val clean = ForeignText.clean((m["text"] as? JsonPrimitive)?.contentOrNull, MESSAGE_LENGTH) ?: return@let null
                PublisherMessage(clean, (m["level"] as? JsonPrimitive)?.contentOrNull == "warning")
            }
            return ServerNotice(version, message)
        }
    }
}

/** Plain dotted version names ("0.9.1"), compared number by number. */
object AppVersion {
    private val FORMAT = Regex("[0-9]{1,4}(\\.[0-9]{1,4}){1,3}")

    fun parse(name: String): List<Int>? = name.trim().takeIf { FORMAT.matches(it) }?.split('.')?.map { it.toInt() }

    /** True only when both names are valid and [latest] is strictly newer than [current] ("0.9.1-debug" counts as 0.9.1). */
    fun isNewer(latest: String, current: String): Boolean {
        val a = parse(latest) ?: return false
        val b = parse(current.substringBefore('-')) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
