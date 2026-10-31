package app.gallium.wallet.core.chain

import java.math.BigDecimal

/**
 * The wallet's worth in dollars, for the total on the home screen.
 *
 * USDC counts at $1. EURC counts at the euro rate when one is known. USYC has no price source on Arc
 * (its contract exposes no price), so it is never guessed: it is left out and listed in [Total.left].
 */
object PortfolioValue {

    /**
     * [usd] is the exact (unrounded) sum of everything that could be priced; [converted] is true when a currency
     * rate went into it (so the figure is approximate); [left] are held assets that couldn't be counted.
     */
    data class Total(val usd: BigDecimal, val converted: Boolean, val left: Set<Asset>)

    /** Dollar value of one balance, or null when there is no price for it. */
    fun usd(asset: Asset, amount: TokenAmount, eurUsd: BigDecimal?): BigDecimal? = when (asset) {
        Asset.USDC -> amount.toBigDecimal()
        Asset.EURC -> eurUsd?.let { amount.toBigDecimal().multiply(it) }
        Asset.USYC -> null
    }

    fun total(balances: Map<Asset, TokenAmount>, eurUsd: BigDecimal?): Total {
        var sum = BigDecimal.ZERO
        var converted = false
        val left = mutableSetOf<Asset>()
        for ((asset, amount) in balances) {
            if (amount.isZero) continue
            val value = usd(asset, amount, eurUsd)
            if (value == null) {
                left += asset
            } else {
                sum += value
                if (asset != Asset.USDC) converted = true
            }
        }
        return Total(sum, converted, left)
    }
}
