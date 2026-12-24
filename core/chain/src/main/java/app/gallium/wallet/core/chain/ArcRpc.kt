package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.Keccak256
import app.gallium.wallet.core.crypto.SignedTransactionFields
import java.math.BigInteger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * [ChainRpc] over a standard Ethereum JSON-RPC endpoint (Circle's Arc RPC).
 * Before the first real request it checks the endpoint's chain ID, so a wrong or swapped URL
 * can never show balances or take transactions for another chain.
 */
class ArcRpc(override val network: ArcNetwork, private val rpc: JsonRpcClient) : ChainRpc {

    private val chainCheck = Mutex()
    private var chainVerified = false

    override suspend fun nativeBalance(address: EvmAddress): TokenAmount {
        verifyChain()
        val result = rpc.call("eth_getBalance", buildJsonArray { add(address.checksummed); add("latest") })
        return TokenAmount(quantity(result), Usdc.NATIVE_DECIMALS)
    }

    override suspend fun gasPrice(): BigInteger {
        verifyChain()
        return quantity(rpc.call("eth_gasPrice", buildJsonArray { }))
    }

    override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger {
        require(value.decimals == Usdc.NATIVE_DECIMALS) { "Transaction value must be native USDC" }
        verifyChain()
        val call = buildJsonObject {
            put("from", from.checksummed)
            put("to", to.checksummed)
            put("value", HexQuantity.format(value.units))
            if (data.isNotEmpty()) put("data", Hex.encode(data))
        }
        return quantity(rpc.call("eth_estimateGas", buildJsonArray { add(call) }))
    }

    override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray {
        require(value == null || value.decimals == Usdc.NATIVE_DECIMALS) { "Call value must be native USDC" }
        verifyChain()
        val call = buildJsonObject {
            if (from != null) put("from", from.checksummed)
            put("to", to.checksummed)
            if (value != null) put("value", HexQuantity.format(value.units))
            put("data", Hex.encode(data))
        }
        return bytes(rpc.call("eth_call", buildJsonArray { add(call); add("latest") }))
    }

    override suspend fun code(address: EvmAddress): ByteArray {
        verifyChain()
        return bytes(rpc.call("eth_getCode", buildJsonArray { add(address.checksummed); add("latest") }))
    }

    override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray {
        require(slot.size == Abi.WORD) { "A storage slot is 32 bytes" }
        verifyChain()
        val word = bytes(rpc.call("eth_getStorageAt", buildJsonArray { add(address.checksummed); add(Hex.encode(slot)); add("latest") }))
        if (word.size > Abi.WORD) throw ChainException("Storage slot longer than 32 bytes")
        return ByteArray(Abi.WORD - word.size) + word
    }

    override suspend fun feeSuggestion(): FeeSuggestion {
        verifyChain()
        val block = rpc.call("eth_getBlockByNumber", buildJsonArray { add("latest"); add(JsonPrimitive(false)) })
        val baseFee = (block as? JsonObject)?.get("baseFeePerGas") ?: throw ChainException("Block has no base fee")
        val tip = rpc.call("eth_maxPriorityFeePerGas", buildJsonArray { })
        val fees = FeeSuggestion(quantity(baseFee), quantity(tip))
        Fees.ensureReasonable(fees)
        return fees
    }

    override suspend fun nonce(address: EvmAddress): BigInteger {
        verifyChain()
        return quantity(rpc.call("eth_getTransactionCount", buildJsonArray { add(address.checksummed); add("pending") }))
    }

    override suspend fun sendRawTransaction(raw: ByteArray): String {
        verifyChain()
        val result = try {
            rpc.call("eth_sendRawTransaction", buildJsonArray { add(Hex.encode(raw)) })
        } catch (e: ChainException) {
            // After a node dropped the connection mid-send, the next one may say the transaction is already there
            // (or even mined, so its nonce is spent). That is a success, but only the chain can confirm it.
            if (!e.rejectedByNode || !ALREADY_THERE.containsMatchIn(e.message.orEmpty())) throw e
            val known = Hex.encode(Keccak256.hash(raw))
            val found = try {
                rpc.call("eth_getTransactionByHash", buildJsonArray { add(known) }) !is JsonNull
            } catch (_: ChainException) {
                false // the lookup failing says nothing about the transaction: the refusal of the send is what stands
            }
            if (!found) throw e
            return known
        }
        return hash(result)
    }

    override suspend fun receiptStatus(hash: String): ReceiptStatus? {
        verifyChain()
        val receipt = rpc.call("eth_getTransactionReceipt", buildJsonArray { add(hash) })
        if (receipt is JsonNull) return null
        val status = (receipt as? JsonObject)?.get("status") ?: throw ChainException("Receipt has no status")
        return if (quantity(status) == BigInteger.ONE) ReceiptStatus.Success else ReceiptStatus.Failed
    }

    override suspend fun knowsTransaction(hash: String): Boolean {
        require(HASH.matches(hash)) { "Not a transaction hash" }
        verifyChain()
        return rpc.call("eth_getTransactionByHash", buildJsonArray { add(hash) }) !is JsonNull
    }

    override suspend fun signedTransaction(hash: String): SignedTransactionFields? {
        require(HASH.matches(hash)) { "Not a transaction hash" }
        verifyChain()
        return signedFields(rpc.call("eth_getTransactionByHash", buildJsonArray { add(hash) }))
    }

    override suspend fun signedTransactionAt(block: Long, index: Int): SignedTransactionFields? {
        require(block >= 0 && index >= 0) { "Not a place in the chain" }
        verifyChain()
        val params = buildJsonArray {
            add("0x" + block.toString(16))
            add("0x" + index.toString(16))
        }
        return signedFields(rpc.call("eth_getTransactionByBlockNumberAndIndex", params))
    }

    private fun signedFields(reply: JsonElement): SignedTransactionFields? {
        val tx = reply as? JsonObject ?: return null
        return try {
            fun field(name: String) = tx[name]?.takeIf { it !is JsonNull }
            fun number(name: String) = field(name)?.let(::quantity)
            val type = number("type")?.toInt() ?: 0
            SignedTransactionFields(
                type = type,
                chainId = number("chainId") ?: BigInteger.valueOf(network.chainId),
                nonce = number("nonce") ?: return null,
                maxPriorityFeePerGas = number("maxPriorityFeePerGas"),
                maxFeePerGas = number("maxFeePerGas"),
                gasPrice = number("gasPrice"),
                gasLimit = number("gas") ?: return null,
                to = field("to")?.let(::bytes) ?: ByteArray(0),
                value = number("value") ?: return null,
                data = field("input")?.let(::bytes) ?: ByteArray(0),
                hasAccessList = (field("accessList") as? kotlinx.serialization.json.JsonArray)?.isNotEmpty() == true,
                // Type 2 reports the parity as `yParity` and `v`; legacy only `v`.
                v = number("v") ?: number("yParity") ?: return null,
                r = number("r") ?: return null,
                s = number("s") ?: return null,
            )
        } catch (_: ChainException) {
            null
        }
    }

    override suspend fun latestBlockTime(): Long? {
        verifyChain()
        val block = rpc.call("eth_getBlockByNumber", buildJsonArray { add("latest"); add(JsonPrimitive(false)) }) as? JsonObject
        val stamp = block?.get("timestamp") ?: return null
        return try {
            quantity(stamp).takeIf { it.bitLength() < 63 }?.toLong()
        } catch (_: ChainException) {
            null
        }
    }

    private fun bytes(result: JsonElement): ByteArray {
        val text = (result as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw ChainException("Expected bytes")
        return try {
            Hex.decode(text)
        } catch (e: IllegalArgumentException) {
            throw ChainException("Expected bytes", e)
        }
    }

    private fun hash(result: JsonElement): String {
        val text = (result as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (text == null || !HASH.matches(text)) throw ChainException("Expected a transaction hash")
        return text.lowercase()
    }

    private suspend fun verifyChain() = chainCheck.withLock {
        if (chainVerified) return@withLock
        val chainId = quantity(rpc.call("eth_chainId", buildJsonArray { }))
        if (chainId != BigInteger.valueOf(network.chainId)) {
            throw ChainException("Endpoint is on chain $chainId, expected ${network.chainId}")
        }
        chainVerified = true
    }

    private fun quantity(result: JsonElement): BigInteger {
        val text = (result as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw ChainException("Expected a hex quantity")
        return try {
            HexQuantity.parse(text)
        } catch (e: IllegalArgumentException) {
            throw ChainException("Expected a hex quantity", e)
        }
    }
}

private val HASH = Regex("^0x[0-9a-fA-F]{64}$")

/** What nodes say when a transaction they are sent is already known to them or its nonce has been used. */
private val ALREADY_THERE = Regex("already known|known transaction|already imported|nonce too low", RegexOption.IGNORE_CASE)

