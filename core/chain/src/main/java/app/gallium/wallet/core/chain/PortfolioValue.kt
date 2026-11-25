package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A currency the total balance can be shown in. [native] is Circle's token that is worth exactly one unit of it;
 * null for the other currencies, which are always converted from dollars at a central bank's rate.
 * [symbolAfter] puts the symbol after the number, the way those currencies are written ("34,944.67 Kč").
 */
enum class Fiat(val symbol: String, val native: Asset? = null, val symbolAfter: Boolean = false) {
    USD("$", Asset.USDC),
    EUR("€", Asset.EURC),
    CZK("Kč", symbolAfter = true),
    DKK("kr", symbolAfter = true),
    HUF("Ft", symbolAfter = true),
    PLN("zł", symbolAfter = true),
    RON("lei", symbolAfter = true),
    SEK("kr", symbolAfter = true),
    UAH("₴"),
}

/**
 * The wallet's worth in one currency, for the total on the home screen.
 *
 * A currency's own token counts at face value (USDC = $1, EURC = €1); the other one is converted at the euro rate
 * when one is known. Any other currency is worked out in dollars first (EURC at the euro rate) and then multiplied
 * by [perUsd], its units per dollar. USYC has no price source on Arc (its contract exposes no price), so it is never guessed:
 * it is left out and listed in [Total.left].
 */
object PortfolioValue {

    /**
     * [value] is the exact (unrounded) sum, in the chosen currency, of everything that could be priced;
     * [converted] is true when a rate went into it (so the figure is approximate); [left] are held assets
     * that couldn't be counted.
     */
    data class Total(val value: BigDecimal, val converted: Boolean, val left: Set<Asset>)

    /**
     * Value of one balance in [currency], or null when there is no price for it. [eurUsd] is dollars per euro,
     * [perUsd] the units of [currency] per dollar (only for currencies without a token of their own).
     */
    fun value(
        asset: Asset,
        amount: TokenAmount,
        eurUsd: BigDecimal?,
        currency: Fiat = Fiat.USD,
        perUsd: BigDecimal? = null,
    ): BigDecimal? {
        val units = amount.toBigDecimal()
        if (currency.native == null) {
            if (perUsd == null || perUsd.signum() <= 0) return null
            val dollars = when (asset) {
                Asset.USDC -> units
                Asset.EURC -> if (eurUsd == null || eurUsd.signum() <= 0) return null else units.multiply(eurUsd)
                else -> return null // USYC has no price
            }
            return dollars.multiply(perUsd)
        }
        return when {
            asset == currency.native -> units
            asset == Asset.USYC -> null
            eurUsd == null || eurUsd.signum() <= 0 -> null
            currency == Fiat.USD -> units.multiply(eurUsd) // EURC → dollars
            else -> units.divide(eurUsd, DIVISION_SCALE, RoundingMode.DOWN) // USDC → euros
        }
    }

    /** True when showing [balances] in [currency] needs the euro rate. */
    fun needsRate(balances: Map<Asset, TokenAmount>, currency: Fiat): Boolean =
        balances.any { (asset, amount) -> !amount.isZero && asset != currency.native && asset != Asset.USYC }

    /** True when every rate that [balances] need for [currency] is known (so the total is a whole, honest figure). */
    fun ratesKnown(balances: Map<Asset, TokenAmount>, eurUsd: BigDecimal?, currency: Fiat, perUsd: BigDecimal?): Boolean {
        if (!needsRate(balances, currency)) return true
        if (currency.native != null) return eurUsd != null
        return perUsd != null && (balances[Asset.EURC]?.isZero != false || eurUsd != null)
    }

    fun total(
        balances: Map<Asset, TokenAmount>,
        eurUsd: BigDecimal?,
        currency: Fiat = Fiat.USD,
        perUsd: BigDecimal? = null,
    ): Total {
        var sum = BigDecimal.ZERO
        var converted = false
        val left = mutableSetOf<Asset>()
        for ((asset, amount) in balances) {
            if (amount.isZero) continue
            val value = value(asset, amount, eurUsd, currency, perUsd)
            if (value == null) {
                left += asset
            } else {
                sum += value
                if (asset != currency.native) converted = true
            }
        }
        return Total(sum, converted, left)
    }

    /** Enough digits that cutting to cents afterwards is exact for any real balance. */
    private const val DIVISION_SCALE = 18
}

/** Money already worked out in a currency: "$1,563.80", "€1,399.70"; "≈ …" when converted. Always rounded down. */
object FiatFormat {
    fun balance(currency: Fiat, value: BigDecimal): String {
        val shown = value.setScale(2, RoundingMode.DOWN)
        return if (currency.symbolAfter) {
            MoneyText.format(shown, suffix = " " + currency.symbol)
        } else {
            MoneyText.format(shown, prefix = currency.symbol)
        }
    }

    fun approx(currency: Fiat, value: BigDecimal): String = "≈ " + balance(currency, value)
}
