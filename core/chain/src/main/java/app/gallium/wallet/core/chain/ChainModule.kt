package app.gallium.wallet.core.chain

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
internal object ChainModule {

    @Provides
    @Singleton
    fun network(choice: NetworkChoice): ArcNetwork = choice.selected()

    @Provides
    @Singleton
    fun httpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun chainRpc(network: ArcNetwork, http: OkHttpClient): ChainRpc = ArcRpc(network, JsonRpcClient(http, network.rpcUrls, network.chainId))

    @Provides
    @Singleton
    fun explorerApi(network: ArcNetwork, http: OkHttpClient): ExplorerApi =
        when {
            GalliumServer.isConfigured -> ArcscanApi(http, GalliumServer.explorerUrl(network.chainId))
            network.explorerApiAvailable -> ArcscanApi(http, network.explorerUrl)
            else -> UnavailableExplorerApi
        }

    @Provides
    @Singleton
    fun addressRiskApi(http: OkHttpClient): AddressRiskApi =
        if (GalliumServer.isConfigured) ServerAddressRiskApi(http, GalliumServer.baseUrl) else UnavailableAddressRiskApi

    @Provides
    @Singleton
    fun noticeApi(http: OkHttpClient): NoticeApi =
        if (GalliumServer.isConfigured) ServerNoticeApi(http, GalliumServer.baseUrl) else UnavailableNoticeApi

    @Provides
    @Singleton
    fun callExplainApi(http: OkHttpClient): CallExplainApi =
        if (GalliumServer.isConfigured) ServerCallExplainApi(http, GalliumServer.baseUrl) else UnavailableCallExplainApi

    @Provides
    @Singleton
    fun inboxApi(http: OkHttpClient): InboxApi =
        if (GalliumServer.isConfigured) ServerInboxApi(http, GalliumServer.baseUrl) else UnavailableInboxApi

    @Provides
    @Singleton
    fun fxApi(http: OkHttpClient): FxApi = FrankfurterApi(http)
}
