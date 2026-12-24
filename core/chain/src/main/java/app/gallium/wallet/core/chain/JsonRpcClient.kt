package app.gallium.wallet.core.chain

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimal JSON-RPC 2.0 over HTTPS. Nothing is logged: requests contain the user's address.
 *
 * Given several [urls] (Circle's node first, then other providers'), it stays on the first one that works and moves
 * to the next only when a node can't be reached or sends something unusable (no connection, a timeout, an HTTP
 * error, a broken reply). A node that answers with a JSON-RPC error has seen the request and refused it: that
 * answer is final, and asking another node would not change it. A fallback node is first asked for its chain ID
 * and is never used if it is not [expectedChainId]. After [RETRY_FIRST_AFTER_MS] on a fallback, the first node is
 * tried again.
 */
class JsonRpcClient(
    private val http: OkHttpClient,
    private val urls: List<String>,
    private val expectedChainId: Long? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(http: OkHttpClient, url: String) : this(http, listOf(url))

    init {
        require(urls.isNotEmpty()) { "At least one node is needed" }
    }

    /**
     * Counts, on the request's tag, the times it was about to be written to a connection, including the retries OkHttp
     * makes on its own. A request that never got that far (unknown host, connection refused) stays at zero.
     */
    private val counting = http.newBuilder()
        .addNetworkInterceptor { chain ->
            chain.request().tag(AtomicInteger::class.java)?.incrementAndGet()
            chain.proceed(chain.request())
        }
        .build()

    /** What became of the attempts made for one [call]. */
    private class Delivery {
        /** An attempt may have reached a node, and no answer to it came back. */
        var unanswered = false
    }

    private val ids = AtomicLong()
    private val chainChecked = AtomicIntegerArray(urls.size)

    /** The node in use, and when it became so (for going back to the first one). */
    @Volatile private var current = 0
    @Volatile private var since = 0L

    /** Failures carry [ChainException.maybeDelivered] when any attempt made here was left without an answer. */
    suspend fun call(method: String, params: JsonArray): JsonElement {
        val delivery = Delivery()
        try {
            return callNodes(method, params, delivery)
        } catch (e: ChainException) {
            if (!delivery.unanswered) throw e
            throw ChainException(e.message.orEmpty(), e, e.rejectedByNode, e.revertData, e.rateLimited, e.rpcCode, maybeDelivered = true)
        }
    }

    private suspend fun callNodes(method: String, params: JsonArray, delivery: Delivery): JsonElement {
        if (urls.size == 1) return sendRetrying(0, method, params, delivery)
        var failure: ChainException? = null
        for (index in order()) {
            try {
                if (chainChecked.get(index) == WRONG_CHAIN) continue
                verifyChain(index)
                val result = sendRetrying(index, method, params, delivery)
                use(index)
                return result
            } catch (e: ChainException) {
                // A refusal is the node's answer; only a node that could not be used is replaced.
                if (e.rejectedByNode) {
                    use(index)
                    throw e
                }
                failure = e
            }
        }
        throw ChainException("No Arc node could be reached", failure)
    }

    /** The nodes in the order to try: the one in use first (or the first, once it is time to check it again). */
    private fun order(): List<Int> {
        var start = current
        if (start != 0 && now() - since >= RETRY_FIRST_AFTER_MS) {
            start = 0
            since = now() // a failed attempt is not repeated on every call
        }
        return (urls.indices).map { (start + it) % urls.size }
    }

    private fun use(index: Int) {
        if (index != current) {
            current = index
            since = now()
        }
    }

    /** A node other than the first is trusted only after it says it is on the right chain. */
    private suspend fun verifyChain(index: Int) {
        val expected = expectedChainId ?: return
        if (chainChecked.get(index) == CHAIN_OK) return
        val reply = try {
            // Its own record: asking for the chain ID says nothing about the request that follows.
            send(index, "eth_chainId", JsonArray(emptyList()), Delivery())
        } catch (e: ChainException) {
            // Even an error reply means this node isn't usable right now.
            throw ChainException("Node did not answer the chain ID", e)
        }
        val id = try {
            HexQuantity.parse((reply as? JsonPrimitive)?.contentOrNull ?: "")
        } catch (e: IllegalArgumentException) {
            throw ChainException("Node sent a broken chain ID", e)
        }
        if (id != java.math.BigInteger.valueOf(expected)) {
            chainChecked.set(index, WRONG_CHAIN)
            throw ChainException("Node is on chain $id, expected $expected")
        }
        chainChecked.set(index, CHAIN_OK)
    }

    /**
     * Circle's node sits behind a load balancer whose backends are a block apart: one that has not imported the
     * block another just reported answers -32014. The same request a moment later is answered normally.
     */
    private suspend fun sendRetrying(index: Int, method: String, params: JsonArray, delivery: Delivery): JsonElement {
        var attempt = 0
        while (true) {
            try {
                return send(index, method, params, delivery)
            } catch (e: ChainException) {
                if (e.rpcCode != BLOCK_NOT_IMPORTED || attempt >= BLOCK_RETRIES) throw e
                attempt++
                delay(BLOCK_BACKOFF_MS * attempt)
            }
        }
    }

    private suspend fun send(index: Int, method: String, params: JsonArray, delivery: Delivery): JsonElement {
        val id = ids.incrementAndGet()
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val written = AtomicInteger()
        val request = Request.Builder()
            .url(urls[index])
            .post(body.toString().toRequestBody(JSON_TYPE))
            .tag(AtomicInteger::class.java, written)
            .build()
        return try {
            val text = counting.newCall(request).awaitAndRead { response ->
                if (!response.isSuccessful) throw ChainException("HTTP ${response.code} for $method")
                response.boundedString()
            }
            parseResult(method, text, id)
        } catch (e: ChainException) {
            // An error reply answers the attempt it came back on, not one OkHttp silently made before it.
            if (written.get() > if (e.rejectedByNode) 1 else 0) delivery.unanswered = true
            throw e
        }
    }

    private fun parseResult(method: String, text: String, id: Long): JsonElement {
        val reply: JsonObject = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: SerializationException) {
            throw ChainException("Malformed reply to $method", e)
        } catch (e: IllegalArgumentException) {
            throw ChainException("Malformed reply to $method", e)
        }
        // An answer that is not for this request (or not JSON-RPC 2.0) is not an answer: a stale or mixed-up reply must
        // never be taken for the result of a different call.
        val version = reply["jsonrpc"]?.let { (it as? JsonPrimitive)?.contentOrNull }
        if (version != "2.0") throw ChainException("Reply to $method is not JSON-RPC 2.0")
        if ((reply["id"] as? JsonPrimitive)?.longOrNull != id) throw ChainException("Reply to $method is for another request")
        reply["error"]?.takeIf { it != JsonNull }?.let { error ->
            val fields = runCatching { error.jsonObject }.getOrNull()
            val message = runCatching { fields?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull()
            val data = runCatching { fields?.get("data")?.jsonPrimitive?.contentOrNull?.let(Hex::decode) }.getOrNull()
            val code = runCatching { fields?.get("code")?.jsonPrimitive?.longOrNull }.getOrNull()
            throw ChainException("RPC error in $method: ${message ?: "unknown"}", rejectedByNode = true, revertData = data, rpcCode = code)
        }
        return reply["result"] ?: throw ChainException("No result in reply to $method")
    }

    private companion object {
        val JSON_TYPE = "application/json".toMediaType()
        const val CHAIN_OK = 1
        const val WRONG_CHAIN = 2
        const val RETRY_FIRST_AFTER_MS = 5 * 60 * 1000L
        const val BLOCK_NOT_IMPORTED = -32014L
        const val BLOCK_RETRIES = 2
        const val BLOCK_BACKOFF_MS = 300L
    }
}
