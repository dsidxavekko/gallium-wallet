package app.gallium.wallet.core.chain

import java.io.IOException

/**
 * Talking to the network failed: no connection, a server error, or an answer the app doesn't trust.
 * [rejectedByNode] is true when the node answered with a JSON-RPC error — it saw the request and refused it.
 */
class ChainException(
    message: String,
    cause: Throwable? = null,
    val rejectedByNode: Boolean = false,
    /** Revert bytes the node returned with the error (for `eth_call` / `eth_estimateGas`), if any. */
    val revertData: ByteArray? = null,
) : IOException(message, cause)
