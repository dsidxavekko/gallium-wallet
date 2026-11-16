package app.gallium.wallet.core.crypto

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class CryptoModule {
    @Binds
    abstract fun hdWalletFactory(impl: TrustWalletCoreHdWalletFactory): HdWalletFactory

    @Binds
    abstract fun transactionSigner(impl: TrustWalletCoreSigner): TransactionSigner

    @Binds
    abstract fun noteReader(impl: TrustWalletCoreNoteReader): NoteReader
}
