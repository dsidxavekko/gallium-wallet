package app.gallium.wallet.core.crypto

import java.math.BigInteger

/**
 * A signed transaction as a node reports it (`eth_getTransactionByHash`): everything the signature covers, plus (v, r, s).
 * For type 2, [v] is the y-parity (0 or 1); for type 0 it is 27/28 or the EIP-155 value.
 */
class SignedTransactionFields(
    val type: Int,
    val chainId: BigInteger,
    val nonce: BigInteger,
    val maxPriorityFeePerGas: BigInteger?,
    val maxFeePerGas: BigInteger?,
    val gasPrice: BigInteger?,
    val gasLimit: BigInteger,
    /** 20 bytes, or empty for contract creation. */
    val to: ByteArray,
    val value: BigInteger,
    val data: ByteArray,
    val hasAccessList: Boolean,
    val v: BigInteger,
    val r: BigInteger,
    val s: BigInteger,
)

/**
 * Finds a wallet's public key from a transaction it signed: the signature carries it. This is how a sender can write to
 * someone who never shared a key — any past transaction of theirs is enough. The key is accepted only if it hashes to
 * the address it must belong to, so a node or explorer can't hand over somebody else's key.
 */
object SenderKey {

    /** 33-byte compressed key of [owner], or null if [tx] isn't a supported type or wasn't signed by [owner]. */
    fun recover(tx: SignedTransactionFields, owner: EvmAddress): ByteArray? {
        val (hash, parity) = signingHashAndParity(tx) ?: return null
        val uncompressed = Secp256k1.recover(hash, tx.r, tx.s, parity) ?: return null
        if (addressOf(uncompressed) != owner) return null
        return Secp256k1.compress(uncompressed)
    }

    /** Whether [key] (compressed) is the public key of [owner]: for a key read back from storage. */
    fun belongsTo(key: ByteArray, owner: EvmAddress): Boolean =
        key.size == Secp256k1.COMPRESSED_KEY_BYTES && Secp256k1.uncompressed(key)?.let(::addressOf) == owner

    private fun addressOf(uncompressed: ByteArray): EvmAddress =
        EvmAddress.fromAnyCase("0x" + Keccak256.hash(uncompressed.copyOfRange(1, uncompressed.size)).toHex().takeLast(40))

    private fun signingHashAndParity(tx: SignedTransactionFields): Pair<ByteArray, Int>? {
        if (tx.hasAccessList) return null
        return when (tx.type) {
            TYPE_DYNAMIC_FEE -> {
                val parity = tx.v.takeIf { it == BigInteger.ZERO || it == BigInteger.ONE }?.toInt() ?: return null
                val pri = tx.maxPriorityFeePerGas ?: return null
                val max = tx.maxFeePerGas ?: return null
                val body = Rlp.list(
                    listOf(
                        Rlp.uint(tx.chainId), Rlp.uint(tx.nonce), Rlp.uint(pri), Rlp.uint(max), Rlp.uint(tx.gasLimit),
                        Rlp.bytes(tx.to), Rlp.uint(tx.value), Rlp.bytes(tx.data), Rlp.list(emptyList()),
                    ),
                )
                Keccak256.hash(byteArrayOf(TYPE_DYNAMIC_FEE.toByte()) + body) to parity
            }
            TYPE_LEGACY -> {
                val gasPrice = tx.gasPrice ?: return null
                val base = listOf(Rlp.uint(tx.nonce), Rlp.uint(gasPrice), Rlp.uint(tx.gasLimit), Rlp.bytes(tx.to), Rlp.uint(tx.value), Rlp.bytes(tx.data))
                val v = tx.v
                when {
                    v == BigInteger.valueOf(27) || v == BigInteger.valueOf(28) -> Keccak256.hash(Rlp.list(base)) to (v.toInt() - 27)
                    v >= BigInteger.valueOf(35) -> {
                        val shifted = v - BigInteger.valueOf(35)
                        // EIP-155: v = chainId · 2 + 35 + parity. The chain in v must be the chain the node reports.
                        if (shifted.shiftRight(1) != tx.chainId) return null
                        val parity = shifted.testBit(0).let { if (it) 1 else 0 }
                        Keccak256.hash(Rlp.list(base + listOf(Rlp.uint(tx.chainId), Rlp.uint(BigInteger.ZERO), Rlp.uint(BigInteger.ZERO)))) to parity
                    }
                    else -> null
                }
            }
            else -> null
        }
    }

    private const val TYPE_LEGACY = 0
    private const val TYPE_DYNAMIC_FEE = 2
}
