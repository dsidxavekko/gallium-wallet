package app.gallium.wallet.core.chain

/**
 * Blockscout PRO API: one host for every chain (`https://api.blockscout.com/<chainId>/...`), the same routes as the
 * explorer's own API, but not behind a bot check. Needs a key, which is injected at build time from
 * `blockscout.key` in the developer's Gradle properties and is never in the repository.
 */
object BlockscoutPro {
    /** The key, or empty when the build has none. */
    val apiKey: String get() = BuildConfig.BLOCKSCOUT_API_KEY

    val isConfigured: Boolean get() = apiKey.isNotBlank()

    fun baseUrl(chainId: Long): String = "https://api.blockscout.com/$chainId"
}
