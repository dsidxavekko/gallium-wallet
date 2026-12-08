package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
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

enum class RiskLevel { Green, Yellow, Red }

/** Who the address is to the person: someone they pay, or an app that holds a permission to spend their tokens. */
enum class AddressRole { Recipient, Spender }

/**
 * The server's opinion of an address. [summary] is one or two plain sentences, or null when the server's text was
 * not fit to show: the colour is still good, and the screen then uses its own words for it.
 */
data class AddressRisk(val level: RiskLevel, val summary: String?)

/**
 * An extra opinion on the recipient, from the user's own server. Advisory only: it never blocks a payment,
 * and "green" is not a promise that an address is safe.
 */
interface AddressRiskApi {
    /** False when this build has no server to ask: the screen then doesn't offer the check at all. */
    val isAvailable: Boolean

    /**
     * Throws [ChainException] when the server can't be reached or its answer makes no sense. For a [AddressRole.Spender]
     * the server judges an app's contract (published code, age) and its advice is about removing the permission.
     */
    suspend fun check(address: EvmAddress, chainId: Long, role: AddressRole = AddressRole.Recipient): AddressRisk
}

/** No server configured (the build has no `gallium.server`). */
object UnavailableAddressRiskApi : AddressRiskApi {
    override val isAvailable: Boolean = false

    override suspend fun check(address: EvmAddress, chainId: Long, role: AddressRole): AddressRisk =
        throw ChainException("No server configured")
}

/**
 * The Gallium server's `POST /v1/address-risk`. What leaves the phone is the recipient's address and the chain ID:
 * no seed phrase, no keys, no own address. The server keeps no logs of requests or IP addresses.
 */
class ServerAddressRiskApi(http: OkHttpClient, private val baseUrl: String) : AddressRiskApi {

    // The server must answer in a few seconds, or the check isn't worth waiting for.
    private val http = http.newBuilder().callTimeout(CALL_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS).build()

    override val isAvailable: Boolean = true

    override suspend fun check(address: EvmAddress, chainId: Long, role: AddressRole): AddressRisk {
        val body = buildJsonObject {
            put("address", address.checksummed)
            put("chainId", chainId)
            if (role == AddressRole.Spender) put("role", "spender")
        }.toString().toRequestBody(JSON)
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/v1/address-risk").post(body).build()
        val text = http.newCall(request).awaitAndRead { response ->
            if (!response.isSuccessful) throw ChainException("Address check HTTP ${response.code}")
            response.boundedString(MAX_SUMMARY_REPLY_BYTES)
        }
        return parse(text)
    }

    internal companion object {
        private val JSON = "application/json".toMediaType()
        private const val CALL_TIMEOUT_SECONDS = 6L
        private const val SUMMARY_LENGTH = 200

        fun parse(text: String): AddressRisk {
            val json = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (e: SerializationException) {
                throw ChainException("Malformed address check reply", e)
            } ?: throw ChainException("Malformed address check reply")
            // An unknown colour is a broken reply, never silently "green".
            val level = when ((json["level"] as? JsonPrimitive)?.contentOrNull) {
                "green" -> RiskLevel.Green
                "yellow" -> RiskLevel.Yellow
                "red" -> RiskLevel.Red
                else -> throw ChainException("Unknown risk level")
            }
            // Text from a server is still someone else's text: stripped, cut, and dropped if it carries a link.
            val summary = ForeignText.clean((json["summary"] as? JsonPrimitive)?.contentOrNull, SUMMARY_LENGTH)
            return AddressRisk(level, summary)
        }
    }
}
