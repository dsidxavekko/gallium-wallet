package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.RoundingMode

/** A currency the total balance can be shown in. [native] is Circle's token that is worth exactly one unit of it. */
enum class Fiat(val symbol: String, val native: Asset) {
    USD("$", Asset.USDC),
    EUR("€", Asset.EURC),
}

/**
 * The wallet's worth in one currency, for the total on the home screen.
 *
 * A currency's own token counts at face value (USDC = $1, EURC = €1); the other one is converted at the euro rate
 * when one is known. USYC has no price source on Arc (its contract exposes no price), so it is never guessed:
 * it is left out and listed in [Total.left].
 */
object PortfolioValue {

    /**
     * [value] is the exact (unrounded) sum, in the chosen currency, of everything that could be priced;
     * [converted] is true when a rate went into it (so the figure is approximate); [left] are held assets
     * that couldn't be counted.
     */
    data class Total(val value: BigDecimal, val converted: Boolean, val left: Set<Asset>)

    /** Value of one balance in [currency], or null when there is no price for it. [eurUsd] is dollars per euro. */
    fun value(asset: Asset, amount: TokenAmount, eurUsd: BigDecimal?, currency: Fiat = Fiat.USD): BigDecimal? {
        val units = amount.toBigDecimal()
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

    fun total(balances: Map<Asset, TokenAmount>, eurUsd: BigDecimal?, currency: Fiat = Fiat.USD): Total {
        var sum = BigDecimal.ZERO
        var converted = false
        val left = mutableSetOf<Asset>()
        for ((asset, amount) in balances) {
            if (amount.isZero) continue
            val value = value(asset, amount, eurUsd, currency)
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
    fun balance(currency: Fiat, value: BigDecimal): String =
        MoneyText.format(value.setScale(2, RoundingMode.DOWN), prefix = currency.symbol)

    fun approx(currency: Fiat, value: BigDecimal): String = "≈ " + balance(currency, value)
}
