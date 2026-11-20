package app.gallium.wallet.core.chain

/**
 * The user's own server. The address comes from `gallium.server` in the developer's Gradle properties (or the
 * `GALLIUM_SERVER` env var) at build time. It is not a secret, but it is per developer (a local server differs
 * from a hosted one). Empty means this build has no server, and the features that need one are hidden.
 */
object GalliumServer {
    val baseUrl: String get() = BuildConfig.GALLIUM_SERVER_URL

    val isConfigured: Boolean get() = baseUrl.isNotBlank()

    /** The server's read-only explorer window for [chainId]; it holds the explorer key, so the app carries none. */
    fun explorerUrl(chainId: Long): String = "${baseUrl.trimEnd('/')}/v1/explorer/$chainId"
}
