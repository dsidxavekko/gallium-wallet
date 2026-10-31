package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc

/**
 * A dollar amount typed by a person: "12", "12.5", "$12.50", "12,50" (comma from local keyboards).
 * At most 6 decimals (USDC's ERC-20 precision); returns native USDC (18 decimals), or null if it isn't a number.
 */
internal fun parseDollars(text: String): TokenAmount? {
    val cleaned = text.trim().removePrefix("$").trim().replace(',', '.')
    val erc20 = TokenAmount.parse(cleaned, Usdc.ERC20_DECIMALS) ?: return null
    return Usdc.erc20ToNative(erc20)
}

/** Native USDC as text for the amount field: up to 6 decimals, rounded down, no trailing zeros. */
internal fun dollarsText(native: TokenAmount): String =
    Usdc.nativeToErc20(native).toBigDecimal().stripTrailingZeros().toPlainString()
