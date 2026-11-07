package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import java.math.BigDecimal

sealed interface RateCheck {
    data object Ok : RateCheck

    /** The pool pays more than [MAX_SHORTFALL_PERCENT] % less than the ECB rate says it should. */
    data class BadRate(val poolRate: BigDecimal, val fairRate: BigDecimal) : RateCheck

    /** No reference rate (never fetched and offline): the swap is blocked rather than trusted blindly. */
    data object NoReferenceRate : RateCheck
}

/**
 * Refuses a swap whose price is clearly worse than the European Central Bank's rate: a thin or manipulated pool
 * (testnet's is nearly empty) would otherwise quietly eat a large part of the money.
 */
object RateGuard {
    const val MAX_SHORTFALL_PERCENT = 1

    /** [dollarsPerEuro] is the ECB rate from `ExchangeRates.eurUsd()`, or null when unknown. */
    fun check(quote: SwapQuote, dollarsPerEuro: BigDecimal?): RateCheck {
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
