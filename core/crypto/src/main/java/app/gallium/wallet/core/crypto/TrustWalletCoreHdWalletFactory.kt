package app.gallium.wallet.core.crypto

import javax.inject.Inject
import javax.inject.Singleton
import wallet.core.jni.CoinType
import wallet.core.jni.HDWallet
import wallet.core.jni.Mnemonic

/**
 * [HdWalletFactory] backed by Trust Wallet Core. No passphrase (BIP-39 "25th word") is used,
 * so addresses match MetaMask and other EVM wallets.
 */
@Singleton
class TrustWalletCoreHdWalletFactory @Inject constructor() : HdWalletFactory {

    init {
        NativeLibrary.ensureLoaded()
    }

    override fun generate(wordCount: Int): SeedPhrase {
        val strengthBits = when (wordCount) {
            12 -> 128
            24 -> 256
            else -> throw IllegalArgumentException("Word count must be 12 or 24")
        }
        val mnemonic = HDWallet(strengthBits, NO_PASSPHRASE).mnemonic()
        return checkNotNull(SeedPhrase.parse(mnemonic)) { "Wallet Core returned an unexpected phrase" }
    }

    override fun isValid(phrase: SeedPhrase): Boolean = Mnemonic.isValid(phrase.reveal())

    override fun isValidWord(word: String): Boolean = Mnemonic.isValidWord(word)

    override fun suggest(prefix: String, limit: Int): List<String> {
        if (prefix.isEmpty()) return emptyList()
        // Wallet Core returns matches as one space-separated string.
        return Mnemonic.suggest(prefix).split(' ').filter { it.isNotEmpty() }.take(limit)
    }

    override fun address(phrase: SeedPhrase): EvmAddress {
        require(isValid(phrase)) { "Invalid seed phrase" }
        // ETHEREUM uses the standard EVM path m/44'/60'/0'/0/0, which Arc shares.
        val address = HDWallet(phrase.reveal(), NO_PASSPHRASE).getAddressForCoin(CoinType.ETHEREUM)
        return EvmAddress.fromAnyCase(address)
    }

    private companion object {
        const val NO_PASSPHRASE = ""
    }
}

internal object NativeLibrary {
    private val loaded by lazy { System.loadLibrary("TrustWalletCore") }

    fun ensureLoaded() = loaded
}
