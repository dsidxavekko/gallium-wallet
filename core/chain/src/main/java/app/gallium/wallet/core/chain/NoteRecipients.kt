package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SenderKey
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Whether a note can be written to an address, and with which key. */
sealed interface NoteKey {
    /** The 33-byte compressed public key, proven to belong to the address. */
    class Ready(val key: ByteArray) : NoteKey

    /** The address has never signed a transaction we can read, so its key isn't known. */
    data object NotYet : NoteKey

    /** Not checked: no explorer on this network, or no connection. Sending without a note is still fine. */
    data object Unavailable : NoteKey
}

/**
 * Finds the public key a note is encrypted to. A wallet's key isn't public until it signs something, but then it never
 * goes away: any past transaction of the recipient carries it in its signature. So nobody exchanges keys: the app looks up
 * the recipient's latest transactions, recovers the key from one, and checks that it hashes to the recipient's address.
 */
@Singleton
class NoteRecipients @Inject constructor(
    private val rpc: ChainRpc,
    private val explorer: ExplorerApi,
    private val network: ArcNetwork,
) {
    private val known = ConcurrentHashMap<EvmAddress, ByteArray>()

    suspend fun keyOf(address: EvmAddress): NoteKey {
        known[address]?.let { return NoteKey.Ready(it) }
        if (!network.explorerApiAvailable) return NoteKey.Unavailable
        return try {
            // A few tries: the newest transaction might be of a shape whose signer can't be recovered.
            for (tx in explorer.sentTransactions(address).take(MAX_TRIES)) {
                val fields = rpc.signedTransaction(tx.hash) ?: continue
                val key = SenderKey.recover(fields, address) ?: continue
                known[address] = key
                return NoteKey.Ready(key)
            }
            NoteKey.NotYet
        } catch (_: ChainException) {
            NoteKey.Unavailable
        }
    }

    private companion object {
        const val MAX_TRIES = 3
    }
}
