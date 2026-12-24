package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SignedTransactionFields
import java.math.BigInteger

/**
 * Reads from and sends to the Arc chain. An interface so the source can later be the user's own server.
 * All USDC amounts here are native (18 decimals) — convert only through [Usdc].
 */
interface ChainRpc {
    val network: ArcNetwork

    /** USDC balance as the gas token sees it, 18 decimals. */
    suspend fun nativeBalance(address: EvmAddress): TokenAmount

    /**
     * Current legacy price of one unit of gas, in native USDC units (18 decimals). Information only: transactions are
     * EIP-1559 and are priced from [feeSuggestion]; this is never a `maxFeePerGas`.
     */
    suspend fun gasPrice(): BigInteger

    /** Gas a call would use. [value] is native USDC. */
    suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray = ByteArray(0)): BigInteger

    /**
     * Runs a call against the latest block without sending anything and returns its result bytes.
     * A revert throws [ChainException] with [ChainException.revertData].
     */
    suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress? = null, value: TokenAmount? = null): ByteArray

    /** Deployed code at [address]; empty for an ordinary wallet address. */
    suspend fun code(address: EvmAddress): ByteArray

    /** One 32-byte storage slot of a contract (how proxies keep the address of their code). */
    suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray

    /** EIP-1559 prices right now: base fee of the latest block and the suggested tip. */
    suspend fun feeSuggestion(): FeeSuggestion

    /** Next nonce for [address], counting transactions still waiting in the pool. */
    suspend fun nonce(address: EvmAddress): BigInteger

    /** Hands a signed transaction to the network; returns its hash as reported by the node. */
    suspend fun sendRawTransaction(raw: ByteArray): String

    /** Outcome of a sent transaction, or null while it isn't in a block yet. */
    suspend fun receiptStatus(hash: String): ReceiptStatus?

    /**
     * Whether the node has the transaction [hash] at all (waiting in its pool or mined). Null when the source can't
     * tell; then nothing may be concluded from it.
     */
    suspend fun knowsTransaction(hash: String): Boolean? = null

    /**
     * A mined transaction with its signature, or null if the node doesn't know it (or it isn't a shape whose signer can be
     * recovered). Only used to find a wallet's public key; sources that can't answer simply don't override this.
     */
    suspend fun signedTransaction(hash: String): SignedTransactionFields? = null

    /**
     * The same, found by block number and place in the block. Arc nodes forget a transaction's hash after some days
     * but still serve it from its block.
     */
    suspend fun signedTransactionAt(block: Long, index: Int): SignedTransactionFields? = null

    /**
     * The timestamp (seconds) of the latest block: the chain's own clock, which deadlines and expiries are judged by.
     * Null when the source can't tell; callers then fall back to the phone's clock.
     */
    suspend fun latestBlockTime(): Long? = null
}

enum class ReceiptStatus { Success, Failed }
