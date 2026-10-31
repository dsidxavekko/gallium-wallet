package app.gallium.wallet.core.data

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun seedVault(impl: KeystoreSeedVault): SeedVault

    @Binds
    abstract fun appSettings(impl: DataStoreAppSettings): AppSettings

    companion object {
        /** Contacts sit next to the wallet files: no backup, encrypted with their own Keystore key. */
        @Provides
        @Singleton
        fun contactBook(@ApplicationContext context: Context): ContactBook = FileContactBook(
            file = File(File(context.noBackupFilesDir, "wallet").apply { mkdirs() }, "contacts.enc"),
            sealer = KeystoreSealer("gallium_contacts"),
            now = System::currentTimeMillis,
            io = Dispatchers.IO,
        )
    }
}
