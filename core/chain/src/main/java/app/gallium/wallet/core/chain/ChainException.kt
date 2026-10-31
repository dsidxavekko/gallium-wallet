package app.gallium.wallet.core.chain

import java.io.IOException

/** Talking to the network failed: no connection, a server error, or an answer the app doesn't trust. */
class ChainException(message: String, cause: Throwable? = null) : IOException(message, cause)
