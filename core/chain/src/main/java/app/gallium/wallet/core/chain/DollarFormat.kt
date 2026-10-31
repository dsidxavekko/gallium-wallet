package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Dollar amounts for people, e.g. "$1,234.56". USD-pegged tokens only (USDC = $1).
 * Rounding always favours the user's safety: balances round down (never show money that isn't there),
 * fees round up (never hide a cost).
 */
object DollarFormat {
    private val CENT = BigDecimal("0.01")

    /** "$1,234.56", rounded down to the cent. */
    fun balance(amount: TokenAmount): String = balance(amount.toBigDecimal())

    /** A dollar value already worked out (e.g. euros at today's rate), rounded down to the cent. */
    fun balance(value: BigDecimal): String = format(value.setScale(2, RoundingMode.DOWN))

    /** "≈ $279.30": a converted value, rounded down, marked as approximate. */
    fun approx(value: BigDecimal): String = "≈ " + balance(value)

    /** "$0.02", rounded up to the cent; "< $0.01" for a fee that is above zero but under a cent. */
    fun fee(amount: TokenAmount): String {
        val value = amount.toBigDecimal()
        if (value.signum() > 0 && value < CENT) return "< ${format(CENT)}"
        return format(value.setScale(2, RoundingMode.UP))
    }

    /**
     * A transfer amount as the user chose it: "$12.50", "$0.000001". At least 2 and at most 6 decimals
     * (USDC precision); anything finer, such as dust in a native "Max" amount, is cut off, never rounded up.
     */
    fun amount(amount: TokenAmount): String =
        format(MoneyText.exact(amount.toBigDecimal(), MAX_SHOWN_DECIMALS), maxDecimals = MAX_SHOWN_DECIMALS)

    private const val MAX_SHOWN_DECIMALS = 6

    private fun format(value: BigDecimal, maxDecimals: Int = 2): String = MoneyText.format(value, prefix = "$", maxDecimals = maxDecimals)
}

/** Shared number formatting for money: "€1,234.56", "12.5 USYC". English-only in v1. */
internal object MoneyText {
    /** [value] must already have the scale to show (between 2 and [maxDecimals]); nothing is rounded here. */
    fun format(value: BigDecimal, prefix: String = "", suffix: String = "", maxDecimals: Int = 2): String {
        // A new instance per call: DecimalFormat isn't thread-safe.
        val pattern = DecimalFormat("#,##0.00" + "#".repeat(maxDecimals - 2), DecimalFormatSymbols(Locale.US))
        pattern.roundingMode = RoundingMode.UNNECESSARY
        return prefix + pattern.format(value) + suffix
    }

    /** At least 2 and at most [maxDecimals] decimals; finer digits are cut off, never rounded up. */
    fun exact(value: BigDecimal, maxDecimals: Int): BigDecimal {
        val cut = value.setScale(maxDecimals, RoundingMode.DOWN).stripTrailingZeros()
        return cut.setScale(maxOf(2, cut.scale()), RoundingMode.UNNECESSARY)
    }
}
