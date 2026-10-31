package app.gallium.wallet.core.crypto

import java.math.BigInteger

/** An EIP-1559 (type 2) transaction. Amounts are integers in the chain's smallest units (wei-like, 18 decimals on Arc). */
class Eip1559Transaction(
    val chainId: Long,
    val nonce: BigInteger,
    val maxPriorityFeePerGas: BigInteger,
    val maxFeePerGas: BigInteger,
    val gasLimit: BigInteger,
    val to: EvmAddress,
    val value: BigInteger,
    val data: ByteArray = ByteArray(0),
) {
    init {
        require(chainId > 0) { "Chain ID must be positive" }
        listOf(nonce, maxPriorityFeePerGas, maxFeePerGas, gasLimit, value).forEach {
            require(it.signum() >= 0 && it.bitLength() <= 256) { "Field out of uint256 range" }
        }
        require(maxPriorityFeePerGas <= maxFeePerGas) { "Priority fee can't exceed max fee" }
    }
}

/** Raw bytes ready for `eth_sendRawTransaction`, and the transaction hash ("0x…", 32 bytes). */
class SignedTransaction(val raw: ByteArray, val hash: String) {
    val rawHex: String get() = "0x" + raw.toHex()
}

/** Signs transactions with the key of the first account (m/44'/60'/0'/0/0). */
interface TransactionSigner {
    /**
     * Signs [tx]. Fails if the phrase's address isn't [expectedFrom] — a guard against signing
     * with the wrong wallet if storage ever got mixed up.
     */
    fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
