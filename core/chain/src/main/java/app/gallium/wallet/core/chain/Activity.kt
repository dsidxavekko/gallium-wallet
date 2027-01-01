package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import java.math.BigInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A transaction as the explorer indexed it: sent by the wallet, or sending native USDC to it. */
data class ExplorerTx(
    val hash: String,
    val from: EvmAddress,
    /** Null for contract creation. */
    val to: EvmAddress?,
    /** Native USDC (18 decimals) the transaction carried. */
    val value: TokenAmount,
    val input: ByteArray,
    /** Native USDC actually paid. */
    val fee: TokenAmount,
    val failed: Boolean,
    /** Unix seconds. */
    val timestamp: Long,
    /** Explorer's name for [to] (for a proxy, its implementation), if verified. */
    val toName: String?,
    /** Block number and place in the block: a node finds an old transaction by these when the hash no longer does. */
    val block: Long? = null,
    val index: Int? = null,
    /** The contract this transaction deployed, when [to] is null and it succeeded. */
    val createdContract: EvmAddress? = null,
)

/** An ERC-20 `Transfer` event touching the wallet. Native USDC transfers on Arc emit one too (from the 0x3600… contract). */
data class ExplorerTokenTransfer(
    val hash: String,
    val from: EvmAddress,
    val to: EvmAddress,
    val token: EvmAddress,
    /** From the token contract: untrusted, any token can call itself "USDC". */
    val symbol: String?,
    val decimals: Int?,
    val units: BigInteger,
    val timestamp: Long,
)

/**
 * Money in history. [asset] is set only for Circle's own contracts (by address, never by symbol);
 * [symbol] is whatever the token says about itself. Native USDC uses [Usdc.ERC20_ADDRESS] as [token].
 */
data class Money(val token: EvmAddress, val asset: Asset?, val symbol: String?, val amount: TokenAmount?)

/** One line of history, newest first. [fee] is set for transactions the wallet itself sent. */
data class Activity(
    val hash: String,
    /** Unix seconds. */
    val timestamp: Long,
    val kind: Kind,
    val fee: TokenAmount? = null,
    val failed: Boolean = false,
    /** The encrypted payment note riding in this transfer, as 0x-hex (see `NoteCipher`), if it carried one. */
    val note: String? = null,
    /** Which of the entries of one transaction this is, counting from 0 (one transaction can move several tokens). */
    val position: Int = 0,
) {
    /** Tells apart the entries of one transaction; the plain [hash] for the first (or only) one. */
    val id: String get() = if (position == 0) hash else "$hash-$position"

    sealed interface Kind {
        data class Sent(val money: Money, val to: EvmAddress) : Kind

        data class Received(val money: Money, val from: EvmAddress) : Kind

        data class Approved(val token: Money, val spender: EvmAddress, val unlimited: Boolean) : Kind

        data class Revoked(val token: Money, val spender: EvmAddress) : Kind

        /**
         * Circle money that left in a transaction the wallet didn't send: an app holding a permission (or whoever else
         * may move it) took it. [to] is where it went.
         */
        data class Taken(val money: Money, val to: EvmAddress) : Kind

        /** Any other contract call ("Used XyloRouter"). [money] is the native USDC it carried, if any. */
        data class Called(val contract: EvmAddress, val money: Money? = null) : Kind

        /** The wallet deployed a contract; [contract] is [NO_CONTRACT] when none came out of it (it failed). */
        data class Created(val contract: EvmAddress, val money: Money? = null) : Kind
    }

    /** The other side, for names: the recipient, the sender, the app given a permission, the contract used. */
    val counterparty: EvmAddress
        get() = when (kind) {
            is Kind.Sent -> kind.to
            is Kind.Received -> kind.from
            is Kind.Taken -> kind.to
            is Kind.Approved -> kind.spender
            is Kind.Revoked -> kind.spender
            is Kind.Called -> kind.contract
            is Kind.Created -> kind.contract
        }

    /**
     * Circle's own money that was created on Arc for this wallet, such as USDC moved from another network: nobody here sent
     * it, so the chain names the zero address. Any other token can claim the same, and doesn't count.
     */
    val fromCircle: Boolean get() = kind is Kind.Received && kind.from == NO_CONTRACT && kind.money.asset != null

    companion object {
        /** Stands in for the address of a contract that was never created. */
        val NO_CONTRACT: EvmAddress = EvmAddress.fromAnyCase("0x" + "0".repeat(40))
    }
}

/** Finds a payment note in a transaction's call data: on its own (native USDC) or after an ERC-20 `transfer` call. */
object PaymentNote {
    private const val TRANSFER_CALL_BYTES = 4 + 2 * Abi.WORD

    /** The sealed note bytes in [input], or null if there are none. */
    fun inCallData(input: ByteArray): ByteArray? = when {
        input.isEmpty() -> null
        NoteCipher.looksLikeNote(input) -> input
        input.size > TRANSFER_CALL_BYTES && Abi.selector(input) == Erc20.TRANSFER ->
            input.copyOfRange(TRANSFER_CALL_BYTES, input.size).takeIf(NoteCipher::looksLikeNote)
        else -> null
    }

    /**
     * Whether [input] is exactly a note and not just call data that begins like one: a sealed note is a whole number of
     * [BLOCK_BYTES] blocks. Anything else is a contract call and must not be listed as a plain payment.
     */
    fun isWholeNote(input: ByteArray): Boolean = NoteCipher.looksLikeNote(input) && input.size % BLOCK_BYTES == 0

    private const val BLOCK_BYTES = 64
}

/** Gives every entry after the first of the same transaction its own [Activity.position]. */
private fun numbered(items: List<Activity>): List<Activity> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val position = seen[item.hash] ?: 0
        seen[item.hash] = position + 1
        item.copy(position = position)
    }
}

/** Turns explorer records into [Activity]. Pure: no network. */
object HistoryBuilder {

    fun build(
        owner: EvmAddress,
        network: ArcNetwork,
        txs: List<ExplorerTx>,
        transfers: List<ExplorerTokenTransfer>,
        /**
         * [txs] holds every transaction the wallet sent after this time (Unix seconds). Money leaving in a later
         * transaction that isn't among them was taken by someone else; before it, nothing can be said.
         */
        ownSentSince: Long = 0,
    ): List<Activity> {
        fun money(token: EvmAddress, units: BigInteger?, decimals: Int?, symbol: String?): Money {
            val asset = network.assetOf(token)
            // Decimals of Circle's own tokens are known; for any other token trust only what it reported.
            val knownDecimals = when (asset) {
                Asset.USDC -> decimals ?: Usdc.ERC20_DECIMALS
                null -> decimals
                else -> asset.decimals
            }
            // The explorer's numbers are checked when read; checked again here, since this must never crash the history.
            val fits = units != null && units.signum() >= 0 && units.bitLength() <= 256
            val amount = if (fits && knownDecimals != null && knownDecimals in 0..TokenAmount.MAX_DECIMALS) TokenAmount(units!!, knownDecimals) else null
            return Money(token, asset, symbol ?: asset?.symbol, amount)
        }

        // Looked up by key: a long history has thousands of both.
        val byHashAndToken = HashMap<Pair<String, EvmAddress>, ExplorerTokenTransfer>()
        val byToken = HashMap<EvmAddress, ExplorerTokenTransfer>()
        for (t in transfers) {
            byHashAndToken.putIfAbsent(t.hash to t.token, t)
            byToken.putIfAbsent(t.token, t)
        }
        fun tokenInfo(hash: String, token: EvmAddress) = byHashAndToken[hash to token] ?: byToken[token]

        val activities = ArrayList<Activity>()
        val sent = txs.filter { it.from == owner }
        fun noteOf(tx: ExplorerTx?): String? = tx?.input?.let(PaymentNote::inCallData)?.let(Hex::encode)
        /** The native USDC [tx] carried, or null if none. */
        fun carried(tx: ExplorerTx): Money? =
            if (tx.value.isZero) null else Money(Usdc.ERC20_ADDRESS, Asset.USDC, Asset.USDC.symbol, tx.value)

        for (tx in sent) {
            val to = tx.to
            if (to == null) {
                // Deploying a contract costs a fee (and maybe money) like any other transaction.
                val kind = Activity.Kind.Created(tx.createdContract ?: Activity.NO_CONTRACT, carried(tx))
                activities += Activity(tx.hash, tx.timestamp, kind, fee = tx.fee, failed = tx.failed)
                continue
            }
            val note = noteOf(tx)
            // A bare note travels with the money it is a note to; with no money it is just a call to a contract.
            val kind: Activity.Kind = if (tx.input.isEmpty() || (!tx.value.isZero && PaymentNote.isWholeNote(tx.input))) {
                Activity.Kind.Sent(Money(Usdc.ERC20_ADDRESS, Asset.USDC, Asset.USDC.symbol, tx.value), to)
            } else {
                when (val effect = CallDecoder.decode(to, TokenAmount.zero(Usdc.NATIVE_DECIMALS), tx.input).firstOrNull()) {
                    is TxEffect.SendsToken -> {
                        val info = tokenInfo(tx.hash, effect.token)
                        Activity.Kind.Sent(money(effect.token, effect.amount, info?.decimals, info?.symbol), effect.to)
                    }
                    is TxEffect.GrantsAllowance -> {
                        val info = tokenInfo(tx.hash, effect.token)
                        Activity.Kind.Approved(money(effect.token, effect.amount, info?.decimals, info?.symbol), effect.spender, effect.unlimited)
                    }
                    is TxEffect.RevokesAllowance -> {
                        val info = tokenInfo(tx.hash, effect.token)
                        Activity.Kind.Revoked(money(effect.token, null, info?.decimals, info?.symbol), effect.spender)
                    }
                    else -> Activity.Kind.Called(to, carried(tx))
                }
            }
            activities += Activity(tx.hash, tx.timestamp, kind, fee = tx.fee, failed = tx.failed, note = note)
        }

        val sentHashes = sent.map { it.hash }.toSet()
        val receivedHashes = HashSet<String>()
        val txsByHash = txs.groupBy { it.hash }
        for (t in transfers) {
            // Zero-value transfers are the usual address-poisoning trick: never shown.
            if (t.to != owner || t.from == owner || t.hash in sentHashes || t.units.signum() == 0) continue
            receivedHashes += t.hash
            // The note, if any, rides in the transaction itself; only from the sender of this very transfer.
            val note = noteOf(txsByHash[t.hash]?.firstOrNull { it.from == t.from })
            activities += Activity(t.hash, t.timestamp, Activity.Kind.Received(money(t.token, t.units, t.decimals, t.symbol), t.from), note = note)
        }
        // Circle's money only, by contract address: any other token can emit a transfer "from" anyone at all.
        for (t in transfers) {
            if (t.from != owner || t.to == owner || t.hash in sentHashes || t.units.signum() == 0) continue
            if (network.assetOf(t.token) == null || t.timestamp <= ownSentSince) continue
            activities += Activity(t.hash, t.timestamp, Activity.Kind.Taken(money(t.token, t.units, t.decimals, t.symbol), t.to))
        }
        // Native USDC that came without a Transfer event (shouldn't happen on Arc, but don't lose money from view).
        for (tx in txs) {
            if (tx.to != owner || tx.from == owner || tx.failed || tx.value.isZero || tx.hash in receivedHashes) continue
            activities += Activity(tx.hash, tx.timestamp, Activity.Kind.Received(Money(Usdc.ERC20_ADDRESS, Asset.USDC, Asset.USDC.symbol, tx.value), tx.from), note = noteOf(tx))
        }
        return numbered(activities.sortedWith(compareByDescending<Activity> { it.timestamp }.thenBy { it.hash }))
    }
}

/**
 * History as JSON for the on-device cache: the entries, contract names, the addresses the wallet has sent to and the notes
 * of received tokens. Unknown or broken entries are dropped, and a file without the newer parts reads as before.
 */
object ActivityCodec {

    fun encode(
        items: List<Activity>,
        names: Map<EvmAddress, String>,
        recipients: Collection<EvmAddress> = emptyList(),
        notes: Map<String, String> = emptyMap(),
    ): String = buildJsonObject {
        put("v", 1)
        put("items", buildJsonArray { items.forEach { add(item(it)) } })
        put("names", buildJsonObject { names.forEach { (address, name) -> put(address.checksummed, name) } })
        put("recipients", buildJsonArray { recipients.forEach { add(JsonPrimitive(it.checksummed)) } })
        put("notes", buildJsonObject { notes.forEach { (hash, note) -> put(hash, note) } })
    }.toString()

    /** Addresses the wallet has sent to, oldest first. */
    fun decodeRecipients(text: String): List<EvmAddress> {
        val list = parse(text)?.get("recipients") as? JsonArray ?: return emptyList()
        return list.mapNotNull { runCatching { EvmAddress.fromAnyCase((it as JsonPrimitive).content) }.getOrNull() }
    }

    /** Sealed notes (0x-hex) by transaction hash, oldest first. */
    fun decodeNotes(text: String): Map<String, String> {
        val notes = parse(text)?.get("notes") as? JsonObject ?: return emptyMap()
        val kept = LinkedHashMap<String, String>()
        for ((hash, value) in notes) {
            val note = (value as? JsonPrimitive)?.contentOrNull ?: continue
            if (isNote(note)) kept[hash] = note
        }
        return kept
    }

    private fun parse(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()

    private fun isNote(hex: String): Boolean = runCatching { NoteCipher.looksLikeNote(Hex.decode(hex)) }.getOrDefault(false)

    fun decode(text: String, network: ArcNetwork): Pair<List<Activity>, Map<EvmAddress, String>> {
        val root = parse(text) ?: return emptyList<Activity>() to emptyMap()
        val items = (root["items"] as? JsonArray)?.mapNotNull { runCatching { item(it as JsonObject, network) }.getOrNull() }.orEmpty()
        val names = (root["names"] as? JsonObject)?.mapNotNull { (key, value) ->
            runCatching { EvmAddress.fromAnyCase(key) to value.jsonPrimitive.content }.getOrNull()
        }?.toMap().orEmpty()
        return numbered(items) to names
    }

    private fun item(a: Activity): JsonObject = buildJsonObject {
        put("hash", a.hash)
        put("time", a.timestamp)
        a.fee?.let { put("fee", it.units.toString()) }
        put("failed", a.failed)
        a.note?.let { put("note", it) }
        when (val k = a.kind) {
            is Activity.Kind.Sent -> { put("k", "sent"); money(k.money); put("who", k.to.checksummed) }
            is Activity.Kind.Received -> { put("k", "received"); money(k.money); put("who", k.from.checksummed) }
            is Activity.Kind.Taken -> { put("k", "taken"); money(k.money); put("who", k.to.checksummed) }
            is Activity.Kind.Approved -> { put("k", "approved"); money(k.token); put("who", k.spender.checksummed); put("unlimited", k.unlimited) }
            is Activity.Kind.Revoked -> { put("k", "revoked"); money(k.token); put("who", k.spender.checksummed) }
            is Activity.Kind.Called -> { put("k", "called"); k.money?.let { money(it) }; put("who", k.contract.checksummed) }
            is Activity.Kind.Created -> { put("k", "created"); k.money?.let { money(it) }; put("who", k.contract.checksummed) }
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.money(m: Money) {
        put("token", m.token.checksummed)
        m.symbol?.let { put("symbol", it) }
        m.amount?.let { put("units", it.units.toString()); put("decimals", it.decimals) }
    }

    private fun item(o: JsonObject, network: ArcNetwork): Activity {
        fun text(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        val who = EvmAddress.fromAnyCase(text("who")!!)
        val money by lazy {
            val token = EvmAddress.fromAnyCase(text("token")!!)
            val units = text("units")?.let(::BigInteger)
            val decimals = text("decimals")?.toInt()
            Money(token, network.assetOf(token), text("symbol"), if (units != null && decimals != null) TokenAmount(units, decimals) else null)
        }
        val kind = when (text("k")) {
            "sent" -> Activity.Kind.Sent(money, who)
            "received" -> Activity.Kind.Received(money, who)
            "taken" -> Activity.Kind.Taken(money, who)
            "approved" -> Activity.Kind.Approved(money, who, (o["unlimited"] as? JsonPrimitive)?.booleanOrNull == true)
            "revoked" -> Activity.Kind.Revoked(money, who)
            "called" -> Activity.Kind.Called(who, if ("token" in o) money else null)
            "created" -> Activity.Kind.Created(who, if ("token" in o) money else null)
            else -> error("Unknown kind")
        }
        return Activity(
            hash = text("hash")!!,
            timestamp = text("time")!!.toLong(),
            kind = kind,
            fee = text("fee")?.let { TokenAmount(BigInteger(it), Usdc.NATIVE_DECIMALS) },
            failed = (o["failed"] as? JsonPrimitive)?.booleanOrNull == true,
            // Kept only if it still looks like a note: a damaged cache must not carry anything else into the screen.
            note = text("note")?.takeIf(::isNote),
        )
    }
}
