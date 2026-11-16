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
) {
    sealed interface Kind {
        data class Sent(val money: Money, val to: EvmAddress) : Kind

        data class Received(val money: Money, val from: EvmAddress) : Kind

        data class Approved(val token: Money, val spender: EvmAddress, val unlimited: Boolean) : Kind

        data class Revoked(val token: Money, val spender: EvmAddress) : Kind

        /** Any other contract call ("Used XyloRouter"). */
        data class Called(val contract: EvmAddress) : Kind
    }

    /** The other side, for names: the recipient, the sender, the app given a permission, the contract used. */
    val counterparty: EvmAddress
        get() = when (kind) {
            is Kind.Sent -> kind.to
            is Kind.Received -> kind.from
            is Kind.Approved -> kind.spender
            is Kind.Revoked -> kind.spender
            is Kind.Called -> kind.contract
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
}

/** Turns explorer records into [Activity]. Pure: no network. */
object HistoryBuilder {

    fun build(
        owner: EvmAddress,
        network: ArcNetwork,
        txs: List<ExplorerTx>,
        transfers: List<ExplorerTokenTransfer>,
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

        fun tokenInfo(hash: String, token: EvmAddress) = transfers.firstOrNull { it.hash == hash && it.token == token }
            ?: transfers.firstOrNull { it.token == token }

        val activities = ArrayList<Activity>()
        val sent = txs.filter { it.from == owner }
        fun noteOf(tx: ExplorerTx?): String? = tx?.input?.let(PaymentNote::inCallData)?.let(Hex::encode)
        for (tx in sent) {
            val to = tx.to ?: continue
            val note = noteOf(tx)
            val kind: Activity.Kind = if (tx.input.isEmpty() || (note != null && NoteCipher.looksLikeNote(tx.input))) {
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
                    else -> Activity.Kind.Called(to)
                }
            }
            activities += Activity(tx.hash, tx.timestamp, kind, fee = tx.fee, failed = tx.failed, note = note)
        }

        val sentHashes = sent.map { it.hash }.toSet()
        val receivedHashes = HashSet<String>()
        for (t in transfers) {
            // Zero-value transfers are the usual address-poisoning trick: never shown.
            if (t.to != owner || t.from == owner || t.hash in sentHashes || t.units.signum() == 0) continue
            receivedHashes += t.hash
            // The note, if any, rides in the transaction itself; only from the sender of this very transfer.
            val note = noteOf(txs.firstOrNull { it.hash == t.hash && it.from == t.from })
            activities += Activity(t.hash, t.timestamp, Activity.Kind.Received(money(t.token, t.units, t.decimals, t.symbol), t.from), note = note)
        }
        // Native USDC that came without a Transfer event (shouldn't happen on Arc, but don't lose money from view).
        for (tx in txs) {
            if (tx.to != owner || tx.from == owner || tx.failed || tx.value.isZero || tx.hash in receivedHashes) continue
            activities += Activity(tx.hash, tx.timestamp, Activity.Kind.Received(Money(Usdc.ERC20_ADDRESS, Asset.USDC, Asset.USDC.symbol, tx.value), tx.from), note = noteOf(tx))
        }
        return activities.sortedWith(compareByDescending<Activity> { it.timestamp }.thenBy { it.hash })
    }
}

/** History (and contract names) as JSON for the on-device cache. Unknown or broken entries are dropped. */
object ActivityCodec {

    fun encode(items: List<Activity>, names: Map<EvmAddress, String>): String = buildJsonObject {
        put("v", 1)
        put("items", buildJsonArray { items.forEach { add(item(it)) } })
        put("names", buildJsonObject { names.forEach { (address, name) -> put(address.checksummed, name) } })
    }.toString()

    fun decode(text: String, network: ArcNetwork): Pair<List<Activity>, Map<EvmAddress, String>> {
        val root = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return emptyList<Activity>() to emptyMap()
        val items = (root["items"] as? JsonArray)?.mapNotNull { runCatching { item(it as JsonObject, network) }.getOrNull() }.orEmpty()
        val names = (root["names"] as? JsonObject)?.mapNotNull { (key, value) ->
            runCatching { EvmAddress.fromAnyCase(key) to value.jsonPrimitive.content }.getOrNull()
        }?.toMap().orEmpty()
        return items to names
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
            is Activity.Kind.Approved -> { put("k", "approved"); money(k.token); put("who", k.spender.checksummed); put("unlimited", k.unlimited) }
            is Activity.Kind.Revoked -> { put("k", "revoked"); money(k.token); put("who", k.spender.checksummed) }
            is Activity.Kind.Called -> { put("k", "called"); put("who", k.contract.checksummed) }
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
            "approved" -> Activity.Kind.Approved(money, who, (o["unlimited"] as? JsonPrimitive)?.booleanOrNull == true)
            "revoked" -> Activity.Kind.Revoked(money, who)
            "called" -> Activity.Kind.Called(who)
            else -> error("Unknown kind")
        }
        return Activity(
            hash = text("hash")!!,
            timestamp = text("time")!!.toLong(),
            kind = kind,
            fee = text("fee")?.let { TokenAmount(BigInteger(it), Usdc.NATIVE_DECIMALS) },
            failed = (o["failed"] as? JsonPrimitive)?.booleanOrNull == true,
            // Kept only if it still looks like a note: a damaged cache must not carry anything else into the screen.
            note = text("note")?.takeIf { runCatching { NoteCipher.looksLikeNote(Hex.decode(it)) }.getOrDefault(false) },
        )
    }
}
