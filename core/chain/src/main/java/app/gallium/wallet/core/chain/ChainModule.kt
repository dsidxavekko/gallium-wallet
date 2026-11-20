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
    fun chainRpc(network: ArcNetwork, http: OkHttpClient): ChainRpc = ArcRpc(network, JsonRpcClient(http, network.rpcUrl))

    @Provides
    @Singleton
    fun explorerApi(network: ArcNetwork, http: OkHttpClient): ExplorerApi =
        when {
            BlockscoutPro.isConfigured -> ArcscanApi(http, BlockscoutPro.baseUrl(network.chainId), BlockscoutPro.apiKey)
            network.explorerApiAvailable -> ArcscanApi(http, network.explorerUrl)
            else -> UnavailableExplorerApi
        }

    @Provides
    @Singleton
    fun addressRiskApi(http: OkHttpClient): AddressRiskApi =
        if (GalliumServer.isConfigured) ServerAddressRiskApi(http, GalliumServer.baseUrl) else UnavailableAddressRiskApi

    @Provides
    @Singleton
    fun fxApi(http: OkHttpClient): FxApi = FrankfurterApi(http)
}
