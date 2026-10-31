package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress

/**
 * An Arc network the app can talk to. Mainnet is added once Circle publishes its endpoints.
 * [eurc] and [usyc] are Circle's official token contracts (docs.arc.io → Contract addresses);
 * USDC's ERC-20 interface is the same on every Arc network ([Usdc.ERC20_ADDRESS]).
 * [faucetUrl] gives free test dollars; only test networks have one (and only they offer the first-transfer tutorial).
 */
data class ArcNetwork(
    val name: String,
    val chainId: Long,
    val rpcUrl: String,
    val explorerUrl: String,
    val eurc: EvmAddress,
    val usyc: EvmAddress,
    val faucetUrl: String? = null,
) {
    /** The contract behind [asset]. For USDC it is the ERC-20 interface of the native balance. */
    fun tokenOf(asset: Asset): EvmAddress = when (asset) {
        Asset.USDC -> Usdc.ERC20_ADDRESS
        Asset.EURC -> eurc
        Asset.USYC -> usyc
    }

    /** The asset whose official contract is [token], or null for any other token (including look-alikes). */
    fun assetOf(token: EvmAddress): Asset? = Asset.entries.firstOrNull { tokenOf(it) == token }

    companion object {
        val TESTNET = ArcNetwork(
            name = "Arc Testnet",
            chainId = 5_042_002,
            rpcUrl = "https://rpc.testnet.arc.network",
            // testnet.arcscan.app redirects here; the API is called directly to skip the redirect.
            explorerUrl = "https://explorer.testnet.arc.io",
            eurc = EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"),
            usyc = EvmAddress("0xe9185F0c5F296Ed1797AaE4238D26CCaBEadb86C"),
            faucetUrl = "https://faucet.circle.com",
        )
    }
}
