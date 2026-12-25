package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SenderKey
import app.gallium.wallet.core.crypto.SignedTransactionFields
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Whether a note can be written to an address, and with which key. */
sealed interface NoteKey {
    /** The 33-byte compressed public key, proven to belong to the address. */
    class Ready(val key: ByteArray) : NoteKey

    /** The address has never signed a transaction we can read, so its key isn't known. */
    data object NotYet : NoteKey

    /**
     * Not checked: no explorer on this network, no connection, or the address has sent something that no node can
     * show any more. Sending without a note is still fine.
     */
    data object Unavailable : NoteKey
}

/**
 * Public keys already found, kept on the device: a key never changes, while the transaction it came from can stop being
 * served. Public data only. An implementation must give back only keys that belong to the address.
 */
interface NoteKeys {
    suspend fun get(address: EvmAddress): ByteArray?

    suspend fun put(address: EvmAddress, key: ByteArray)
}

/** [NoteKeys] that last as long as the process. */
class MemoryNoteKeys : NoteKeys {
    private val keys = ConcurrentHashMap<EvmAddress, ByteArray>()

    override suspend fun get(address: EvmAddress): ByteArray? = keys[address]

    override suspend fun put(address: EvmAddress, key: ByteArray) {
        keys[address] = key
    }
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
    private val store: NoteKeys,
) {
    constructor(rpc: ChainRpc, explorer: ExplorerApi, network: ArcNetwork) : this(rpc, explorer, network, MemoryNoteKeys())

    private val known = ConcurrentHashMap<EvmAddress, ByteArray>()

    suspend fun keyOf(address: EvmAddress): NoteKey {
        known[address]?.let { return NoteKey.Ready(it) }
        store.get(address)?.let {
            known[address] = it
            return NoteKey.Ready(it)
        }
        if (!network.explorerApiAvailable) return NoteKey.Unavailable
        return try {
            var missing = false
            // Several tries: the newest transactions might be of a shape whose signer can't be recovered.
            for (tx in explorer.sentTransactions(address).take(MAX_TRIES)) {
                val fields = fields(tx)
                if (fields == null) {
                    missing = true
                    continue
                }
                val key = SenderKey.recover(fields, address) ?: continue
                return ready(address, key)
            }
            // The explorer lists a transaction that no node shows: the key is public, we just can't read it now. Saying
            // "not yet" would ask the person to pay for publishing a key that already is.
            if (missing) NoteKey.Unavailable else NoteKey.NotYet
        } catch (_: ChainException) {
            NoteKey.Unavailable
        }
    }

    /**
     * Keeps [owner]'s key from a transaction it has just sent, so it isn't looked for again. Does nothing if the node
     * can't show the transaction yet.
     */
    suspend fun remember(owner: EvmAddress, hash: String) {
        try {
            val fields = rpc.signedTransaction(hash) ?: return
            ready(owner, SenderKey.recover(fields, owner) ?: return)
        } catch (_: ChainException) {
            // Looked up later, like anyone's.
        }
    }

    private suspend fun fields(tx: ExplorerTx): SignedTransactionFields? {
        rpc.signedTransaction(tx.hash)?.let { return it }
        val block = tx.block ?: return null
        val index = tx.index ?: return null
        return rpc.signedTransactionAt(block, index)
    }

    private suspend fun ready(address: EvmAddress, key: ByteArray): NoteKey.Ready {
        known[address] = key
        store.put(address, key)
        return NoteKey.Ready(key)
    }

    private companion object {
        const val MAX_TRIES = 20
    }
}
