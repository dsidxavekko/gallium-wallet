package app.gallium.wallet

import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.ProfilePaths
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Debug builds only: the app's own singletons for the duress-vault integration check (`DuressCheckTest` in
 * androidTest), so the test sets up its wallets through the same objects the screens use.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DuressCheckHooks {
    fun seedVault(): SeedVault
    fun decoyWallet(): DecoyWallet
    fun appLock(): AppLock
    fun walletFactory(): HdWalletFactory
    fun profilePaths(): ProfilePaths
}
