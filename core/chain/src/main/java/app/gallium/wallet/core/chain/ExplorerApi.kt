package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** An `Approval(owner, spender, value)` event of an ERC-20 token. */
data class ApprovalEvent(
    val token: EvmAddress,
    val spender: EvmAddress,
    val blockNumber: Long,
    /** Unix seconds, if the explorer reported it. */
    val timestamp: Long?,
    /** The amount the event names, or null if unknown. The token wrote it, so it is no proof of a permission. */
    val amount: BigInteger? = null,
    /** The transaction the event is from, by hash and by place in its block, if the explorer reported them. */
    val transactionHash: String? = null,
    val transactionIndex: Int? = null,
)

/** One page of a long list. [next] asks for the page after it; null when this is the last one. */
data class ExplorerPage<out T>(val items: List<T>, val next: String?)

/** One holder of a token, as the explorer indexed it. */
data class TokenHolder(val address: EvmAddress, val isContract: Boolean, val units: BigInteger)

/**
 * An ERC-20 balance as the explorer indexed it. [name], [symbol] and [decimals] are what the token says about itself;
 * [flaggedAsScam] is the explorer's own reputation mark.
 */
data class ExplorerTokenBalance(
    val token: EvmAddress,
    val name: String?,
    val symbol: String?,
    val decimals: Int?,
    val units: BigInteger,
    val flaggedAsScam: Boolean = false,
)

/** Approval events of one wallet; [complete] is false when there were more than the app is willing to read. */
data class ApprovalLog(val events: List<ApprovalEvent>, val complete: Boolean)

/** Indexed history the RPC node can't answer quickly. An interface so it can later be the user's own server. */
interface ExplorerApi {
    /** Every ERC-20 Approval event ever emitted for [owner], across all tokens (approve() and permit() both emit it). */
    suspend fun approvalEvents(owner: EvmAddress): List<ApprovalEvent>

    /** Like [approvalEvents], and says whether the explorer's answer was cut short (too many events to read them all). */
    suspend fun approvalLog(owner: EvmAddress): ApprovalLog = ApprovalLog(approvalEvents(owner), complete = true)

    /**
     * Like [approvalLog], for one token only. Asked by the token's address, the answer can't be crowded out by the
     * Approval events that other contracts emit in this wallet's name.
     */
    suspend fun tokenApprovalLog(owner: EvmAddress, token: EvmAddress): ApprovalLog =
        approvalLog(owner).let { log -> log.copy(events = log.events.filter { it.token == token }) }

    /** Human name of a verified contract (for a proxy, the name of its implementation), or null. */
    suspend fun contractName(address: EvmAddress): String?

    /** The latest transactions from or to [address] (one page, newest first). */
    suspend fun transactions(address: EvmAddress): List<ExplorerTx>

    /** The latest transactions [address] itself signed (one page, newest first). */
    suspend fun sentTransactions(address: EvmAddress): List<ExplorerTx> = transactions(address).filter { it.from == address }

    /** The latest ERC-20 transfers from or to [address] (one page, newest first). */
    suspend fun tokenTransfers(address: EvmAddress): List<ExplorerTokenTransfer>

    /**
     * One page of [transactions] ([sentOnly]: of [sentTransactions]): the newest for a null [cursor], older ones for the
     * [ExplorerPage.next] of the page before. A source that can't page only has the first one.
     */
    suspend fun transactionsPage(address: EvmAddress, sentOnly: Boolean, cursor: String?): ExplorerPage<ExplorerTx> =
        ExplorerPage(if (cursor != null) emptyList() else if (sentOnly) sentTransactions(address) else transactions(address), next = null)

    /** One page of [tokenTransfers], like [transactionsPage]. */
    suspend fun tokenTransfersPage(address: EvmAddress, cursor: String?): ExplorerPage<ExplorerTokenTransfer> =
        ExplorerPage(if (cursor != null) emptyList() else tokenTransfers(address), next = null)

    /** The largest holders of [token] (one page, biggest first). */
    suspend fun tokenHolders(token: EvmAddress): List<TokenHolder>

    /** Every ERC-20 token [owner] holds, as indexed (may lag a few seconds behind the chain). */
    suspend fun tokenBalances(owner: EvmAddress): List<ExplorerTokenBalance>

    /** Whether the contract's source code is published and verified on the explorer. */
    suspend fun isVerified(contract: EvmAddress): Boolean
}

/**
 * For a network whose explorer can't be queried ([ArcNetwork.explorerApiAvailable] is false): every call fails at once,
 * without a request, so callers take their usual "explorer is down" path and nothing waits on a 403.
 */
object UnavailableExplorerApi : ExplorerApi {
    private fun unavailable(): Nothing = throw ChainException("The explorer isn't available on this network")

    override suspend fun approvalEvents(owner: EvmAddress): List<ApprovalEvent> = unavailable()
    override suspend fun contractName(address: EvmAddress): String? = unavailable()
    override suspend fun transactions(address: EvmAddress): List<ExplorerTx> = unavailable()
    override suspend fun tokenTransfers(address: EvmAddress): List<ExplorerTokenTransfer> = unavailable()
    override suspend fun tokenHolders(token: EvmAddress): List<TokenHolder> = unavailable()
    override suspend fun tokenBalances(owner: EvmAddress): List<ExplorerTokenBalance> = unavailable()
    override suspend fun isVerified(contract: EvmAddress): Boolean = unavailable()
}

/**
 * [ExplorerApi] over Blockscout: the Etherscan-style `getLogs` and the v2 endpoints. Arcscan needs no key.
 */
class ArcscanApi(
    private val http: OkHttpClient,
    private val baseUrl: String,
) : ExplorerApi {

    override suspend fun approvalEvents(owner: EvmAddress): List<ApprovalEvent> = approvalLog(owner).events

    override suspend fun approvalLog(owner: EvmAddress): ApprovalLog = readApprovals(owner, token = null)

    override suspend fun tokenApprovalLog(owner: EvmAddress, token: EvmAddress): ApprovalLog {
        val log = readApprovals(owner, token)
        // A proxy that drops the parameter would answer for every token, so "nothing cut short" would mean nothing here.
        if (log.events.any { it.token != token }) throw ChainException("The explorer ignored the token filter")
        return log
    }

    private suspend fun readApprovals(owner: EvmAddress, token: EvmAddress?): ApprovalLog {
        val ownerTopic = Hex.encode(Abi.word(owner))
        val seen = HashSet<String>()
        val events = ArrayList<ApprovalEvent>()
        var complete = true
        var fromBlock = 0L
        // The explorer returns at most PAGE_SIZE logs per request; continue from the last block seen.
        for (pageNumber in 1..MAX_PAGES) {
            val url = "$baseUrl/api".toHttpUrl().newBuilder()
                .addQueryParameter("module", "logs")
                .addQueryParameter("action", "getLogs")
                .addQueryParameter("fromBlock", fromBlock.toString())
                .addQueryParameter("toBlock", "latest")
                .addQueryParameter("topic0", Erc20.APPROVAL_TOPIC)
                .addQueryParameter("topic1", ownerTopic)
                .addQueryParameter("topic0_1_opr", "and")
                .apply { if (token != null) addQueryParameter("address", token.checksummed) }
                .build()
            // An error comes as `"result": null`: that is not an empty list.
            val page = (getJson(url.toString()) as? JsonObject)?.get("result") as? JsonArray
                ?: throw ChainException("The explorer didn't return a list of events")
            var lastBlock = fromBlock
            for (item in page) {
                val log = item as? JsonObject ?: continue
                // The position moves on even for an event seen before, or a full page of repeats would end the scan.
                lastBlock = maxOf(lastBlock, log.quantity("blockNumber")?.toLong() ?: lastBlock)
                // Without a log index, what tells two events of one transaction apart is the token and what it says.
                val place = log.text("logIndex") ?: "${log.text("address")}:${log["topics"]}:${log.text("data")}"
                val key = "${log.text("transactionHash")}:$place"
                if (!seen.add(key)) continue
                parseApproval(log)?.let(events::add)
            }
            if (page.size < PAGE_SIZE) return ApprovalLog(events, complete)
            if (lastBlock == fromBlock) {
                // A whole page inside one block: the rest of that block can't be reached, so go on after it.
                complete = false
                lastBlock = fromBlock + 1
            }
            fromBlock = lastBlock
        }
        return ApprovalLog(events, complete = false)
    }

    override suspend fun contractName(address: EvmAddress): String? {
        val reply = try {
            getJson("$baseUrl/api/v2/addresses/${address.checksummed}")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val info = reply as? JsonObject ?: return null
        if ((info["is_contract"] as? JsonPrimitive)?.booleanOrNull != true) return null
        val implementation = (info["implementations"] as? JsonArray)?.firstOrNull()?.let { it as? JsonObject }?.text("name")
        // Anyone can name a contract anything: the name is cleaned and cut before it is shown as "the app".
        return ForeignText.clean(implementation ?: info.text("name"), ForeignText.NAME_LENGTH)
    }

    override suspend fun transactions(address: EvmAddress): List<ExplorerTx> = transactionsPage(address, sentOnly = false, cursor = null).items

    override suspend fun sentTransactions(address: EvmAddress): List<ExplorerTx> =
        transactionsPage(address, sentOnly = true, cursor = null).items

    override suspend fun transactionsPage(address: EvmAddress, sentOnly: Boolean, cursor: String?): ExplorerPage<ExplorerTx> {
        val page = getPage("transactions", address, if (sentOnly) "filter=from" else null, cursor)
        val found = items(page).mapNotNull { item ->
            val tx = item as? JsonObject ?: return@mapNotNull null
            runCatching {
                val to = tx["to"] as? JsonObject
                ExplorerTx(
                    hash = txHash(tx.text("hash")),
                    from = EvmAddress.fromAnyCase((tx["from"] as JsonObject).text("hash")!!),
                    to = to?.text("hash")?.let(EvmAddress::fromAnyCase),
                    value = TokenAmount(uint256(tx.text("value") ?: "0"), Usdc.NATIVE_DECIMALS),
                    input = tx.text("raw_input")?.let(Hex::decode) ?: ByteArray(0),
                    fee = TokenAmount(uint256((tx["fee"] as? JsonObject)?.text("value") ?: "0"), Usdc.NATIVE_DECIMALS),
                    failed = tx.text("status") == "error",
                    timestamp = timestamp(tx.text("timestamp")!!),
                    toName = to?.let { (it["implementations"] as? JsonArray)?.firstOrNull()?.let { i -> (i as? JsonObject)?.text("name") } ?: it.text("name") }
                        ?.let { ForeignText.clean(it, ForeignText.NAME_LENGTH) },
                    block = tx.text("block_number")?.toLongOrNull()?.takeIf { it >= 0 },
                    index = tx.text("position")?.toIntOrNull()?.takeIf { it >= 0 },
                    createdContract = (tx["created_contract"] as? JsonObject)?.text("hash")?.let(EvmAddress::fromAnyCase),
                )
            }.getOrNull()
        }
        return ExplorerPage(if (sentOnly) found.filter { it.from == address } else found, nextOf(page))
    }

    override suspend fun tokenTransfers(address: EvmAddress): List<ExplorerTokenTransfer> = tokenTransfersPage(address, cursor = null).items

    override suspend fun tokenTransfersPage(address: EvmAddress, cursor: String?): ExplorerPage<ExplorerTokenTransfer> {
        val page = getPage("token-transfers", address, "type=ERC-20", cursor)
        val found = items(page).mapNotNull { item ->
            val t = item as? JsonObject ?: return@mapNotNull null
            runCatching {
                val token = t["token"] as JsonObject
                ExplorerTokenTransfer(
                    hash = txHash(t.text("transaction_hash")),
                    from = EvmAddress.fromAnyCase((t["from"] as JsonObject).text("hash")!!),
                    to = EvmAddress.fromAnyCase((t["to"] as JsonObject).text("hash")!!),
                    token = EvmAddress.fromAnyCase(token.text("address_hash") ?: token.text("address")!!),
                    symbol = tokenText(token, "symbol", SYMBOL_LENGTH),
                    decimals = token.text("decimals")?.toIntOrNull(),
                    units = uint256((t["total"] as JsonObject).text("value")!!),
                    timestamp = timestamp(t.text("timestamp")!!),
                )
            }.getOrNull()
        }
        return ExplorerPage(found, nextOf(page))
    }

    private suspend fun getPage(list: String, address: EvmAddress, filter: String?, cursor: String?): JsonObject {
        val query = listOfNotNull(filter, cursor).joinToString("&")
        val url = "$baseUrl/api/v2/addresses/${address.checksummed}/$list" + if (query.isEmpty()) "" else "?$query"
        return getJson(url) as? JsonObject ?: throw ChainException("Malformed explorer reply")
    }

    /**
     * The explorer says how to ask for the next page as a handful of names and values, which go back to it as they are.
     * They come from outside, so only plain ones are taken; anything else counts as the end of the list.
     */
    private fun nextOf(page: JsonObject): String? {
        val params = page["next_page_params"] as? JsonObject ?: return null
        if (params.isEmpty() || params.size > MAX_CURSOR_PARAMS) return null
        val query = "https://cursor.invalid/".toHttpUrl().newBuilder()
        for ((name, value) in params) {
            val plain = (value as? JsonPrimitive)?.contentOrNull ?: continue
            if (!CURSOR_NAME.matches(name) || plain.length > MAX_CURSOR_VALUE) return null
            query.addQueryParameter(name, plain)
        }
        return query.build().encodedQuery
    }

    override suspend fun tokenHolders(token: EvmAddress): List<TokenHolder> {
        val page = getJson("$baseUrl/api/v2/tokens/${token.checksummed}/holders") as? JsonObject
            ?: throw ChainException("Malformed explorer reply")
        return items(page).mapNotNull { item ->
            val h = item as? JsonObject ?: return@mapNotNull null
            runCatching {
                val address = h["address"] as JsonObject
                TokenHolder(
                    address = EvmAddress.fromAnyCase(address.text("hash")!!),
                    isContract = (address["is_contract"] as? JsonPrimitive)?.booleanOrNull == true,
                    units = uint256(h.text("value")!!),
                )
            }.getOrNull()
        }
    }

    override suspend fun tokenBalances(owner: EvmAddress): List<ExplorerTokenBalance> {
        val list = getJson("$baseUrl/api/v2/addresses/${owner.checksummed}/token-balances") as? JsonArray
            ?: throw ChainException("Malformed explorer reply")
        return list.mapNotNull { item ->
            val b = item as? JsonObject ?: return@mapNotNull null
            runCatching {
                val token = b["token"] as JsonObject
                if (token.text("type") != "ERC-20") return@mapNotNull null
                ExplorerTokenBalance(
                    token = EvmAddress.fromAnyCase(token.text("address_hash") ?: token.text("address")!!),
                    name = tokenText(token, "name", NAME_LENGTH),
                    symbol = tokenText(token, "symbol", SYMBOL_LENGTH),
                    decimals = token.text("decimals")?.toIntOrNull()?.takeIf { it in 0..TokenAmount.MAX_DECIMALS },
                    units = uint256(b.text("value")!!),
                    flaggedAsScam = token.text("reputation") == "scam",
                )
            }.getOrNull()
        }
    }

    override suspend fun isVerified(contract: EvmAddress): Boolean {
        // An unverified contract still gets a reply, just without "is_verified".
        val info = getJson("$baseUrl/api/v2/smart-contracts/${contract.checksummed}") as? JsonObject ?: return false
        return (info["is_verified"] as? JsonPrimitive)?.booleanOrNull == true
    }

    /**
     * A token amount as the explorer writes it, only if it can be one: 0 ≤ x < 2²⁵⁶. Otherwise it throws, and the
     * `runCatching` around each item drops that item instead of letting the number crash the history or Home.
     */
    private fun uint256(text: String): BigInteger {
        val value = BigInteger(text)
        require(value.signum() >= 0 && value.bitLength() <= 256) { "Not a uint256" }
        return value
    }

    /** A transaction hash goes into a screen route (`activity/<hash>`): only exactly 0x + 64 hex digits. */
    private fun txHash(text: String?): String {
        require(text != null && TX_HASH.matches(text)) { "Not a transaction hash" }
        return text
    }

    /** "2026-10-31T10:55:00.000000Z" → Unix seconds. */
    private fun timestamp(text: String): Long = java.time.Instant.parse(text).epochSecond

    /** ERC-20 approvals have 3 topics and a 32-byte value; ERC-721's same-named event has 4 topics and is skipped. */
    private fun parseApproval(log: JsonObject): ApprovalEvent? {
        val topics = (log["topics"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return null
        if (topics.size != 3 || topics[0] != Erc20.APPROVAL_TOPIC) return null
        val data = log.text("data")?.let { runCatching { Hex.decode(it) }.getOrNull() } ?: return null
        if (data.size != Abi.WORD) return null
        return runCatching {
            ApprovalEvent(
                token = EvmAddress.fromAnyCase(log.text("address")!!),
                spender = Abi.address(Hex.decode(topics[2])),
                blockNumber = log.quantity("blockNumber")?.toLong() ?: 0,
                timestamp = log.quantity("timeStamp")?.toLong(),
                amount = Abi.uint(data),
                transactionHash = log.text("transactionHash")?.takeIf(TX_HASH::matches),
                transactionIndex = log.quantity("transactionIndex")?.takeIf { it.signum() >= 0 && it.bitLength() < 32 }?.toInt(),
            )
        }.getOrNull()
    }

    /** The list of a v2 page. A reply without one is an error, not an empty history: `{}` says nothing about the wallet. */
    private fun items(page: JsonObject): JsonArray =
        page["items"] as? JsonArray ?: throw ChainException("Malformed explorer reply")

    private suspend fun getJson(url: String): JsonElement {
        val request = Request.Builder().url(url).get().build()
        val text = http.newCall(request).awaitAndRead { response ->
            if (response.code == HTTP_TOO_MANY_REQUESTS) throw ChainException("Explorer is busy (HTTP 429)", rateLimited = true)
            if (!response.isSuccessful) throw ChainException("Explorer HTTP ${response.code}")
            response.boundedString()
        }
        return try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw ChainException("Malformed explorer reply", e)
        }
    }

    /**
     * A token's own words about itself. Anyone can deploy a token and call it anything, so hidden and direction-changing
     * characters are removed and the length is cut. Links stay in the text (it is only ever shown as plain text) because
     * a link in a name is exactly what marks a token as junk: [TokenRisk] reads it from here.
     */
    private fun tokenText(token: JsonObject, key: String, maxLength: Int): String? =
        ForeignText.cleanKeepingLinks(token.text(key), maxLength)

    private fun JsonObject.text(key: String): String? = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    /** Blockscout's Etherscan-style API gives numbers as hex strings ("0x42"); decimal is accepted too. */
    private fun JsonObject.quantity(key: String): BigInteger? {
        val value = text(key) ?: return null
        return runCatching { if (value.startsWith("0x")) HexQuantity.parse(value) else BigInteger(value) }.getOrNull()
    }

    private companion object {
        const val SYMBOL_LENGTH = 12

        /** Longer than what the screens show, so a link at the end of a long name still marks the token as junk. */
        const val NAME_LENGTH = 64
        const val PAGE_SIZE = 1000
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val MAX_PAGES = 20
        const val MAX_CURSOR_PARAMS = 12
        const val MAX_CURSOR_VALUE = 80
        val CURSOR_NAME = Regex("^[a-z_]{1,40}$")
        val TX_HASH = Regex("^0x[0-9a-fA-F]{64}$")
    }
}
