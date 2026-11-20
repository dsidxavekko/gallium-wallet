package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress

/**
 * Uniswap v4 on Arc: the deployments (same addresses on testnet and mainnet) and the one pool the wallet uses.
 * Verified on both networks with `eth_getCode` and checksums; mainnet's USDC/EURC pool is deep (about
 * 1 USDC = 0.897 EURC), testnet's is nearly empty, which [RateGuard] catches.
 */
data class SwapContracts(
    val router: EvmAddress,
    val quoter: EvmAddress,
    val permit2: EvmAddress,
) {
    companion object {
        /**
         * Whether the swap button is shown. It was off after the first real run (2026-11-07) and back on after the
         * router's extra `minHopPriceX36` word was found and the app swapped $0.01 both ways on mainnet (2026-11-20).
         */
        const val ENABLED = true

        val ARC = SwapContracts(
            router = EvmAddress("0x4fcA4a51Ab4F23A7447b3284fBd7D73289A89Fb1"),
            quoter = EvmAddress("0x8Dc178eFB8111BB0973Dd9d722ebeFF267c98F94"),
            permit2 = EvmAddress("0x000000000022D473030F116dDEE9F6B43aC78BA3"),
        )
    }
}

/** A v4 pool: two tokens ordered by address, a fee in hundredths of a basis point, a tick spacing and an optional hook. */
data class PoolKey(
    val currency0: EvmAddress,
    val currency1: EvmAddress,
    val fee: Int,
    val tickSpacing: Int,
    val hooks: EvmAddress,
) {
    init {
        require(currency0.checksummed.lowercase() < currency1.checksummed.lowercase()) { "Pool tokens must be sorted by address" }
        require(fee in 0..0xFFFFFF) { "Fee is a uint24" }
    }

    /** True when selling [token] means "currency0 for currency1". */
    fun zeroForOne(selling: EvmAddress): Boolean {
        require(selling == currency0 || selling == currency1) { "Not a token of this pool" }
        return selling == currency0
    }

    companion object {
        const val USDC_EURC_FEE = 500
        const val USDC_EURC_TICK_SPACING = 10
        val NO_HOOKS = EvmAddress("0x0000000000000000000000000000000000000000")

        /** The USDC/EURC pool (fee 0.05 %): USDC through its ERC-20 interface, never the native zero address. */
        fun usdcEurc(eurc: EvmAddress): PoolKey {
            val usdc = Usdc.ERC20_ADDRESS
            val usdcFirst = usdc.checksummed.lowercase() < eurc.checksummed.lowercase()
            return PoolKey(
                currency0 = if (usdcFirst) usdc else eurc,
                currency1 = if (usdcFirst) eurc else usdc,
                fee = USDC_EURC_FEE,
                tickSpacing = USDC_EURC_TICK_SPACING,
                hooks = NO_HOOKS,
            )
        }
    }
}

/** The two assets the swap handles. */
fun Asset.swapPartner(): Asset? = when (this) {
    Asset.USDC -> Asset.EURC
    Asset.EURC -> Asset.USDC
    Asset.USYC -> null
}
