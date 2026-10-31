package app.gallium.wallet.core.chain

/** An Arc network the app can talk to. Mainnet is added once Circle publishes its endpoints. */
data class ArcNetwork(
    val name: String,
    val chainId: Long,
    val rpcUrl: String,
    val explorerUrl: String,
) {
    companion object {
        val TESTNET = ArcNetwork(
            name = "Arc Testnet",
            chainId = 5_042_002,
            rpcUrl = "https://rpc.testnet.arc.network",
            // testnet.arcscan.app redirects here; the API is called directly to skip the redirect.
            explorerUrl = "https://explorer.testnet.arc.io",
        )
    }
}
