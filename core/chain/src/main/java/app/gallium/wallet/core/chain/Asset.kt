package app.gallium.wallet.core.chain

import java.math.RoundingMode

/**
 * Circle's money on Arc that the wallet holds and sends. Contract addresses live in [ArcNetwork].
 *
 * Amounts of an asset always use [decimals]: USDC is the native balance (18 decimals, see [Usdc]),
 * EURC and USYC are plain ERC-20 tokens with 6. People type and see at most 6 decimals of any of them.
 */
enum class Asset(val symbol: String, val decimals: Int) {
    /** US dollars. Also pays every network fee. */
    USDC("USDC", Usdc.NATIVE_DECIMALS),

    /** Euros. */
    EURC("EURC", 6),

    /** US Yield Coin: tokenized money-market fund shares. Only addresses Circle has approved may hold it. */
    USYC("USYC", 6),
    ;

    fun zero() = TokenAmount.zero(decimals)

    /** A typed amount ("12.5") in this asset's units; null if it isn't a number or has more than 6 decimals. */
    fun parse(text: String): TokenAmount? {
        val typed = TokenAmount.parse(text, INPUT_DECIMALS) ?: return null
        return if (this == USDC) Usdc.erc20ToNative(typed) else TokenAmount(typed.units, decimals)
    }

    /** For an amount field: up to 6 decimals, rounded down, no trailing zeros ("12.5"). */
    fun plainText(amount: TokenAmount): String =
        amount.toBigDecimal().setScale(INPUT_DECIMALS, RoundingMode.DOWN).stripTrailingZeros().toPlainString()

    companion object {
        const val INPUT_DECIMALS = 6
    }
}

/**
 * Amounts in the asset's own money: "$1,234.56", "€250.00", "12.5 USYC". USYC isn't worth exactly $1,
 * so it is shown in shares, not dollars. Same rounding rules as [DollarFormat].
 */
object AssetFormat {
    /** A balance, rounded down to 2 decimals. */
    fun balance(asset: Asset, amount: TokenAmount): String = when (asset) {
        Asset.USDC -> DollarFormat.balance(amount)
        else -> money(asset, amount.toBigDecimal().setScale(2, RoundingMode.DOWN), maxDecimals = 2)
    }

    /** A transfer amount as chosen: 2 to 6 decimals, finer digits cut off. */
    fun amount(asset: Asset, amount: TokenAmount): String = when (asset) {
        Asset.USDC -> DollarFormat.amount(amount)
        else -> money(asset, MoneyText.exact(amount.toBigDecimal(), Asset.INPUT_DECIMALS), Asset.INPUT_DECIMALS)
    }

    /** "$", "€", or null when the asset is shown with its symbol after the number. */
    fun prefix(asset: Asset): String? = when (asset) {
        Asset.USDC -> "$"
        Asset.EURC -> "€"
        Asset.USYC -> null
    }

    private fun money(asset: Asset, value: java.math.BigDecimal, maxDecimals: Int): String {
        val prefix = prefix(asset)
        return if (prefix != null) {
            MoneyText.format(value, prefix = prefix, maxDecimals = maxDecimals)
        } else {
            MoneyText.format(value, suffix = " ${asset.symbol}", maxDecimals = maxDecimals)
        }
    }
}
