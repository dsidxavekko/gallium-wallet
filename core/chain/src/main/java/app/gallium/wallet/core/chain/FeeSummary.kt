package app.gallium.wallet.core.chain

import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.YearMonth

/**
 * What the wallet has paid in network fees, worked out from history. Pure: no network.
 *
 * Only transactions the wallet itself sent carry a fee (received money costs the receiver nothing), and failed
 * ones count too, since the fee is paid either way. Fees are native USDC, so they add up exactly in [TokenAmount].
 */
data class FeeSummary(
    /** Fees paid in the clock's current calendar month. */
    val thisMonth: TokenAmount,
    val thisMonthCount: Int,
    /** Fees over everything in the list. */
    val total: TokenAmount,
    val totalCount: Int,
    /** Unix seconds of the oldest transaction counted, or null if there is none. */
    val since: Long?,
) {
    companion object {
        private val ZERO = TokenAmount(BigInteger.ZERO, Usdc.NATIVE_DECIMALS)

        /** Null when the wallet has paid no fee in [items] (nothing to show). */
        fun of(items: List<Activity>, clock: Clock): FeeSummary? {
            val paid = items.filter { it.fee?.decimals == Usdc.NATIVE_DECIMALS }
            if (paid.isEmpty()) return null
            val month = YearMonth.now(clock)
            var monthSum = BigInteger.ZERO
            var monthCount = 0
            var totalSum = BigInteger.ZERO
            for (activity in paid) {
                val fee = activity.fee!!.units
                totalSum += fee
                if (YearMonth.from(Instant.ofEpochSecond(activity.timestamp).atZone(clock.zone)) == month) {
                    monthSum += fee
                    monthCount++
                }
            }
            return FeeSummary(
                thisMonth = ZERO.copy(units = monthSum),
                thisMonthCount = monthCount,
                total = ZERO.copy(units = totalSum),
                totalCount = paid.size,
                since = paid.minOf { it.timestamp },
            )
        }
    }
}
