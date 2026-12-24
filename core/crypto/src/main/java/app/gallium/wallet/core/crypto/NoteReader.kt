package app.gallium.wallet.core.crypto

import javax.inject.Inject
import javax.inject.Singleton
import wallet.core.jni.CoinType
import wallet.core.jni.HDWallet

/** Opens payment notes addressed to this wallet. Needs the phrase, so callers get it from a PIN / biometric approval. */
interface NoteReader {
    /** The text of [payload] if it is a note for the wallet of [phrase], else null (never throws for hostile data). */
    fun read(phrase: SeedPhrase, payload: ByteArray): String?
}

/**
 * [NoteReader] over Trust Wallet Core. The private key is derived for this call only, and the byte array holding it is
 * zeroed afterwards. That is not every copy: the phrase is an ordinary string, and the native wallet and key objects
 * and the curve arithmetic keep their own until memory is reclaimed.
 */
@Singleton
class TrustWalletCoreNoteReader @Inject constructor() : NoteReader {

    init {
        NativeLibrary.ensureLoaded()
    }

    override fun read(phrase: SeedPhrase, payload: ByteArray): String? {
        if (!NoteCipher.looksLikeNote(payload)) return null
        val wallet = HDWallet(phrase.reveal(), NO_PASSPHRASE)
        val privateKey = wallet.getKeyForCoin(CoinType.ETHEREUM)
        val key = privateKey.data()
        try {
            return NoteCipher.decrypt(payload, key)
        } finally {
            key.fill(0)
        }
    }

    private companion object {
        /** No BIP-39 passphrase, as everywhere else, so the key is the one that signs. */
        const val NO_PASSPHRASE = ""
    }
}
