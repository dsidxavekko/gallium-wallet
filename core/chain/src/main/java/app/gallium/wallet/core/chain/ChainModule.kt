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
        // Applies to the user's own server only; every other host is checked by the system as before.
        .certificatePinner(ServerPins.pinner(GalliumServer.baseUrl))
        .build()

    @Provides
    @Singleton
    fun chainRpc(network: ArcNetwork, http: OkHttpClient): ChainRpc =
        ArcRpc(network, JsonRpcClient(http.withoutRedirects(), network.rpcUrls, network.chainId))

    @Provides
    @Singleton
    fun explorerApi(network: ArcNetwork, http: OkHttpClient): ExplorerApi =
        when {
            GalliumServer.isConfigured -> ArcscanApi(http.withoutRedirects(), GalliumServer.explorerUrl(network.chainId))
            network.explorerApiAvailable -> ArcscanApi(http, network.explorerUrl)
            else -> UnavailableExplorerApi
        }

    @Provides
    @Singleton
    fun addressRiskApi(http: OkHttpClient): AddressRiskApi =
        if (GalliumServer.isConfigured) ServerAddressRiskApi(http.withoutRedirects(), GalliumServer.baseUrl) else UnavailableAddressRiskApi

    @Provides
    @Singleton
    fun noticeApi(http: OkHttpClient): NoticeApi =
        if (GalliumServer.isConfigured) ServerNoticeApi(http.withoutRedirects(), GalliumServer.baseUrl) else UnavailableNoticeApi

    @Provides
    @Singleton
    fun callExplainApi(http: OkHttpClient): CallExplainApi =
        if (GalliumServer.isConfigured) ServerCallExplainApi(http.withoutRedirects(), GalliumServer.baseUrl) else UnavailableCallExplainApi

    @Provides
    @Singleton
    fun inboxApi(http: OkHttpClient): InboxApi =
        if (GalliumServer.isConfigured) ServerInboxApi(http.withoutRedirects(), GalliumServer.baseUrl) else UnavailableInboxApi

    @Provides
    @Singleton
    fun fxApi(http: OkHttpClient): FxApi = FrankfurterApi(http)
}

/**
 * The same client, but a redirect is an answer (a failed one) rather than followed. For the RPC nodes and the user's
 * server: OkHttp turns a POST into a GET on 301 / 302 and drops the body, which would look like a broken node; a
 * redirect there is never expected, so it fails plainly (and the RPC client moves on to the next node).
 */
internal fun OkHttpClient.withoutRedirects(): OkHttpClient =
    newBuilder().followRedirects(false).followSslRedirects(false).build()
