package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import java.math.BigDecimal

sealed interface RateCheck {
    data object Ok : RateCheck

    /** The pool pays more than [MAX_SHORTFALL_PERCENT] % less than the ECB rate says it should. */
    data class BadRate(val poolRate: BigDecimal, val fairRate: BigDecimal) : RateCheck

    /**
     * This amount would move the pool's price by more than [RateGuard.MAX_IMPACT_PERCENT] % compared with a small
     * swap: the pool is too thin for it right now.
     */
    data class BigImpact(val poolRate: BigDecimal, val smallSwapRate: BigDecimal) : RateCheck

    /** No reference rate (never fetched and offline): the swap is blocked rather than trusted blindly. */
    data object NoReferenceRate : RateCheck
}

/**
 * Refuses a swap whose price is clearly worse than the European Central Bank's rate: a thin or manipulated pool
 * (testnet's is nearly empty) would otherwise quietly eat a large part of the money.
 */
object RateGuard {
    const val MAX_SHORTFALL_PERCENT = 1

    /** The most the swap's own size may worsen the price, compared with a small swap in the same pool. */
    const val MAX_IMPACT_PERCENT = 1

    /** The size of the small swap the pool is asked about, in whole units of the asset sold (a dollar or a euro). */
    const val SMALL_SWAP_UNITS = "1"

    /**
     * [dollarsPerEuro] is the ECB rate from `ExchangeRates.eurUsd()`, or null when unknown. [smallSwap] is the pool's
     * answer for a small amount of the same asset ([SMALL_SWAP_UNITS]); it is null when the amount is itself that
     * small or the pool could not be asked, and then only the ECB comparison runs.
     */
    fun check(quote: SwapQuote, dollarsPerEuro: BigDecimal?, smallSwap: SwapQuote? = null): RateCheck {
        val rate = ecb(quote, dollarsPerEuro)
        if (rate != RateCheck.Ok) return rate
        return if (smallSwap == null) RateCheck.Ok else impact(quote, smallSwap)
    }

    /** Compares what one unit buys in [quote] with what it buys in [smallSwap]: exact, no division. */
    private fun impact(quote: SwapQuote, smallSwap: SwapQuote): RateCheck {
        val keep = BigDecimal(100 - MAX_IMPACT_PERCENT)
        val hundred = BigDecimal(100)
        // got/paid >= smallGot/smallPaid * 0.99
        val fine = quote.amountOut.toBigDecimal().multiply(smallSwap.amountIn.toBigDecimal()).multiply(hundred) >=
            smallSwap.amountOut.toBigDecimal().multiply(quote.amountIn.toBigDecimal()).multiply(keep)
        return if (fine) RateCheck.Ok else RateCheck.BigImpact(poolRate = quote.rate, smallSwapRate = smallSwap.rate)
    }

    private fun ecb(quote: SwapQuote, dollarsPerEuro: BigDecimal?): RateCheck {
        if (dollarsPerEuro == null || dollarsPerEuro.signum() <= 0) return RateCheck.NoReferenceRate
        val paid = quote.amountIn.toBigDecimal()
        val got = quote.amountOut.toBigDecimal()
        val keep = BigDecimal(100 - MAX_SHORTFALL_PERCENT)
        val hundred = BigDecimal(100)
        // Exact cross-multiplied comparison, no division: got >= fair * 0.99.
        // Selling USDC, fair = paid / dollarsPerEuro; selling EURC, fair = paid * dollarsPerEuro.
        val fine = when (quote.pay) {
            Asset.USDC -> got.multiply(dollarsPerEuro).multiply(hundred) >= paid.multiply(keep)
            else -> got.multiply(hundred) >= paid.multiply(dollarsPerEuro).multiply(keep)
        }
        if (fine) return RateCheck.Ok
        val fair = when (quote.pay) {
            Asset.USDC -> BigDecimal.ONE.divide(dollarsPerEuro, java.math.MathContext.DECIMAL64)
            else -> dollarsPerEuro
        }
        return RateCheck.BadRate(poolRate = quote.rate, fairRate = fair)
    }
}
