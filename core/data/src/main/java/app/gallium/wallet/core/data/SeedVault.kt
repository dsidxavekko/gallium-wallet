package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase

/** Stores the single wallet of the app: the encrypted seed phrase and its public address. */
interface SeedVault {
    /** True once a wallet has been created or imported. */
    fun hasWallet(): Boolean

    /** Public address of the stored wallet, readable without unlocking. */
    fun address(): EvmAddress?

    /** Encrypts and stores the phrase. Fails if a wallet already exists. */
    fun save(phrase: SeedPhrase, address: EvmAddress)
}
