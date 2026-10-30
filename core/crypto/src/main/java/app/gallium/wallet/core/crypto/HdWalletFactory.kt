package app.gallium.wallet.core.crypto

/** Creates and reads BIP-39 / BIP-44 wallets for Arc (an EVM chain, path m/44'/60'/0'/0/0). */
interface HdWalletFactory {
    /** Generates a new random phrase with [wordCount] words (12 or 24). */
    fun generate(wordCount: Int = 12): SeedPhrase

    /** True if the phrase has a valid BIP-39 checksum and every word is in the English wordlist. */
    fun isValid(phrase: SeedPhrase): Boolean

    /** The first account address for the phrase; matches MetaMask for the same phrase. */
    fun address(phrase: SeedPhrase): EvmAddress
}
