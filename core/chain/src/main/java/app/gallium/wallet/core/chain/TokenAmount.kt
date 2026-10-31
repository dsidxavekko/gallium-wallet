package app.gallium.wallet.core.chain

import java.math.BigDecimal
import java.math.BigInteger

/**
 * A non-negative token amount in the token's smallest units (like cents, but with [decimals] digits).
 * Never a Float/Double: every conversion is exact or rounds in an explicit direction.
 */
data class TokenAmount(val units: BigInteger, val decimals: Int) : Comparable<TokenAmount> {
    init {
        require(units.signum() >= 0) { "Amount can't be negative" }
        require(decimals in 0..MAX_DECIMALS) { "Unsupported decimals: $decimals" }
        require(units.bitLength() <= 256) { "Amount doesn't fit in uint256" }
    }

    val isZero: Boolean get() = units.signum() == 0

    /** Exact value in whole tokens, e.g. 1500000 units with 6 decimals → 1.500000. */
    fun toBigDecimal(): BigDecimal = BigDecimal(units, decimals)

    operator fun plus(other: TokenAmount): TokenAmount {
        require(other.decimals == decimals) { "Can't add amounts with different decimals" }
        return TokenAmount(units + other.units, decimals)
    }

    override fun compareTo(other: TokenAmount): Int {
        require(other.decimals == decimals) { "Can't compare amounts with different decimals" }
        return units.compareTo(other.units)
    }

    companion object {
        const val MAX_DECIMALS = 36

        fun zero(decimals: Int) = TokenAmount(BigInteger.ZERO, decimals)

        /**
         * Parses what a person types: digits with an optional "." and at most [decimals] digits after it
         * ("12", "12.5", ".5", "12."). No signs, exponents, spaces or thousands separators.
         * Returns null instead of rounding — a typed amount must never silently change.
         */
        fun parse(text: String, decimals: Int): TokenAmount? {
            if (text.isEmpty() || text == "." || !PLAIN_NUMBER.matches(text)) return null
            val whole = text.substringBefore('.')
            val fraction = text.substringAfter('.', "")
            if (fraction.length > decimals) return null
            val digits = (whole + fraction.padEnd(decimals, '0')).ifEmpty { "0" }
            val units = BigInteger(digits)
            if (units.bitLength() > 256) return null
            return TokenAmount(units, decimals)
        }

        private val PLAIN_NUMBER = Regex("^[0-9]*\\.?[0-9]*$")
    }
}
