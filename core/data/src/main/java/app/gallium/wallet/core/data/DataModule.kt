package app.gallium.wallet.core.data

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun seedVault(impl: KeystoreSeedVault): SeedVault

    @Binds
    abstract fun appSettings(impl: DataStoreAppSettings): AppSettings
}
