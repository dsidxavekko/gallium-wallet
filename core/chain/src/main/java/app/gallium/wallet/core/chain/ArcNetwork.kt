package app.gallium.wallet.core.chain

import app.gallium.wallet.core.chain.swap.SwapContracts
import app.gallium.wallet.core.crypto.EvmAddress

/**
 * An Arc network the app can talk to. [eurc] and [usyc] are Circle's official token contracts
 * (docs.arc.io → Contract addresses); USDC's ERC-20 interface is the same on every Arc network ([Usdc.ERC20_ADDRESS]).
 * [faucetUrl] gives free test dollars; only test networks have one (and only they offer the first-transfer tutorial).
 * [isTestnet] tells test money from real money. [explorerApiAvailable] is false while the network's explorer can't be
 * queried by an app: history, permissions and other-token lists need it and are switched off there.
 * [rpcUrl] is Circle's own node; [fallbackRpcUrls] are other providers' public nodes, tried only when it can't be
 * reached (see [JsonRpcClient]).
 */
data class ArcNetwork(
    val name: String,
    val chainId: Long,
    val rpcUrl: String,
    val explorerUrl: String,
    val eurc: EvmAddress,
    val usyc: EvmAddress,
    val faucetUrl: String? = null,
    val isTestnet: Boolean = true,
    val explorerApiAvailable: Boolean = true,
    /** Uniswap v4 and Permit2, for swapping USDC and EURC. Same deployments on both networks. */
    val swap: SwapContracts? = SwapContracts.ARC,
    val fallbackRpcUrls: List<String> = emptyList(),
) {
    /** Every node the app may talk to, Circle's first. */
    val rpcUrls: List<String> get() = listOf(rpcUrl) + fallbackRpcUrls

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
            rpcUrl = "https://rpc.testnet.arc.io",
            fallbackRpcUrls = listOf("https://rpc.blockdaemon.testnet.arc.io", "https://rpc.quicknode.testnet.arc.io"),
            // testnet.arcscan.app redirects here; the API is called directly to skip the redirect.
            explorerUrl = "https://explorer.testnet.arc.io",
            eurc = EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"),
            usyc = EvmAddress("0xe9185F0c5F296Ed1797AaE4238D26CCaBEadb86C"),
            faucetUrl = "https://faucet.circle.com",
        )

        /**
         * Live since 2026-09-16. Addresses are from docs.arc.io → Contract addresses and checked on the node
         * (`symbol()` and `decimals()` of each). The explorer's own API sits behind a Cloudflare bot check (HTTP 403), so the app has no explorer data on mainnet.
         */
        val MAINNET = ArcNetwork(
            name = "Arc Mainnet",
            chainId = 5_042,
            rpcUrl = "https://rpc.mainnet.arc.io",
            fallbackRpcUrls = listOf("https://rpc.blockdaemon.mainnet.arc.io", "https://rpc.quicknode.mainnet.arc.io"),
            explorerUrl = "https://explorer.arc.io",
            eurc = EvmAddress("0xbEf5f6d51CB62b58e6A8f77868681825C6fe21c1"),
            usyc = EvmAddress("0x8a5D989Bbb96929F689B0200f435f53dA42bF490"),
            isTestnet = false,
            // Open only through the user's server, which holds the explorer key (none ships in the APK).
            explorerApiAvailable = GalliumServer.isConfigured,
        )

        val ALL = listOf(TESTNET, MAINNET)

        /** The network with [chainId], or null. */
        fun byChainId(chainId: Long): ArcNetwork? = ALL.firstOrNull { it.chainId == chainId }
    }
}
