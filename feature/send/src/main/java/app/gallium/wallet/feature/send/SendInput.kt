package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount

/**
 * An amount typed by a person: "12", "12.5", "$12.50", "€12,50" (comma from local keyboards), "3 USYC".
 * At most 6 decimals; returns the amount in [asset] units (native 18 decimals for USDC), or null if it isn't a number.
 */
internal fun parseAmount(asset: Asset, text: String): TokenAmount? {
    val cleaned = text.trim()
        .removePrefix("$").removePrefix("€")
        .removeSuffix(asset.symbol).removeSuffix(asset.symbol.lowercase())
        .trim()
        .replace(',', '.')
    return asset.parse(cleaned)
}
