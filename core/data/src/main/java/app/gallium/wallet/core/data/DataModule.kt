package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.FxApi
import app.gallium.wallet.core.chain.NoteKeys
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun seedVault(impl: KeystoreSeedVault): SeedVault

    @Binds
    abstract fun appSettings(impl: DataStoreAppSettings): AppSettings

    @Binds
    abstract fun incomingStore(impl: DataStoreIncomingStore): IncomingStore

    @Binds
    abstract fun watchStore(impl: DataStoreWatchStore): WatchStore

    @Binds
    abstract fun ownTransactions(impl: DataStoreWatchStore): OwnTransactions

    @Binds
    abstract fun tokenVisibility(impl: DataStoreTokenVisibility): TokenVisibility

    companion object {
        /** The encrypted phrase backup goes to the person's own Google Drive (hidden app folder). */
        @Provides
        @Singleton
        fun cloudBackup(http: okhttp3.OkHttpClient): CloudBackup = CloudBackup(DriveBackupStore(http))

        /** Euro rate for the dollar total on Home: once a day from the network, cached in preferences. */
        @Provides
        @Singleton
        fun exchangeRates(api: FxApi, cache: DataStoreRateCache): ExchangeRates =
            CachedExchangeRates(api, cache, System::currentTimeMillis, localCache = cache)

        /** Contacts sit next to the wallet files: no backup, encrypted with their own Keystore key. */
        @Provides
        @Singleton
        fun contactBook(files: WalletFiles): ContactBook = FileContactBook(
            file = files.file("contacts.enc"),
            sealer = KeystoreSealer("gallium_contacts"),
            now = System::currentTimeMillis,
            io = Dispatchers.IO,
        )

        /** Transfers set for later: reminders only (no signatures), encrypted with their own Keystore key. */
        @Provides
        @Singleton
        fun scheduledTransfers(files: WalletFiles): ScheduledTransfers = FileScheduledTransfers(
            file = files.file("scheduled.enc"),
            sealer = KeystoreSealer("gallium_scheduled"),
            io = Dispatchers.IO,
        )

        /** Split bills: who was asked for how much. Notes only, encrypted with their own Keystore key. */
        @Provides
        @Singleton
        fun splitBills(files: WalletFiles): SplitBills = FileSplitBills(
            file = files.file("bills.enc"),
            sealer = KeystoreSealer("gallium_bills"),
            io = Dispatchers.IO,
        )

        /** The text of payment notes: what was sent, and what was opened with the PIN. Encrypted with its own Keystore key. */
        @Provides
        @Singleton
        fun paymentNotes(files: WalletFiles): PaymentNotes = FilePaymentNotes(
            file = files.file("notes.enc"),
            sealer = KeystoreSealer("gallium_notes"),
            io = Dispatchers.IO,
        )

        /** Public keys found for payment notes, so a key once read doesn't depend on the chain still serving it. */
        @Provides
        @Singleton
        fun noteKeys(files: WalletFiles): NoteKeys = FileNoteKeys(
            file = files.file("notekeys.enc"),
            sealer = KeystoreSealer("gallium_notekeys"),
            io = Dispatchers.IO,
        )

        /** History cache: encrypted like contacts, with its own key. */
        @Provides
        @Singleton
        fun activityRepository(
            files: WalletFiles,
            seedVault: SeedVault,
            explorer: ExplorerApi,
            network: ArcNetwork,
        ): ActivityRepository = ActivityRepository(
            seedVault = seedVault,
            explorer = explorer,
            network = network,
            // One file per network: testnet history must never show up on mainnet.
            cacheFile = files.file(if (network.isTestnet) "history.enc" else "history-${network.chainId}.enc"),
            sealer = KeystoreSealer("gallium_history"),
            now = System::currentTimeMillis,
            io = Dispatchers.IO,
        )
    }
}
