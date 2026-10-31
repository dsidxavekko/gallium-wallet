package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc

/**
 * Pulls an address out of what a QR code holds: a bare address, or an EIP-681 link such as
 * "ethereum:0xAbc…@5042002?value=1". Returns the address text for the normal EIP-55 check, or null.
 */
internal fun addressFromScan(text: String): String? {
    val trimmed = text.trim()
    val body = if (trimmed.startsWith("ethereum:", ignoreCase = true)) {
        trimmed.substringAfter(':').removePrefix("pay-")
    } else {
        trimmed
    }
    val candidate = body.takeWhile { it != '@' && it != '/' && it != '?' }
    return candidate.takeIf { ADDRESS_SHAPE.matches(it) }
}

private val ADDRESS_SHAPE = Regex("^0x[0-9a-fA-F]{40}$")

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
