package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class FeeSummaryTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC)
    private val someone = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val money = Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger("1000000"), 6))

    private fun fee(units: String) = TokenAmount(BigInteger(units), Usdc.NATIVE_DECIMALS)
    private fun sent(at: String, fee: TokenAmount?, failed: Boolean = false) =
        Activity(at, Instant.parse(at).epochSecond, Activity.Kind.Sent(money, someone), fee, failed)

    @Test fun `no sent transactions gives nothing to show`() {
        val received = Activity("0x1", 1_793_448_000L, Activity.Kind.Received(money, someone))
        assertNull(FeeSummary.of(emptyList(), clock))
        assertNull(FeeSummary.of(listOf(received), clock))
    }

    @Test fun `adds fees exactly and splits the current month from the rest`() {
        val items = listOf(
            sent("2026-11-16T10:00:00Z", fee("1126475000000000")),
            sent("2026-11-01T00:00:00Z", fee("430500000000000")),
            sent("2026-10-31T23:59:59Z", fee("840000000000000")),
        )
        val summary = FeeSummary.of(items, clock)!!
        assertEquals(fee("1556975000000000"), summary.thisMonth)
        assertEquals(2, summary.thisMonthCount)
        assertEquals(fee("2396975000000000"), summary.total)
        assertEquals(3, summary.totalCount)
        assertEquals(Instant.parse("2026-10-31T23:59:59Z").epochSecond, summary.since)
    }

    @Test fun `failed transactions still cost a fee`() {
        val summary = FeeSummary.of(listOf(sent("2026-11-10T10:00:00Z", fee("500000000000000"), failed = true)), clock)!!
        assertEquals(fee("500000000000000"), summary.total)
    }

    @Test fun `month edges follow the clock's time zone`() {
        val kyiv = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.ofHours(2))
        // 22:30 UTC on Oct 31 is already Nov 1 at 00:30 in UTC+2.
        val summary = FeeSummary.of(listOf(sent("2026-10-31T22:30:00Z", fee("1000"))), kyiv)!!
        assertEquals(1, summary.thisMonthCount)
    }

    @Test fun `fees in other decimals are ignored`() {
        assertNull(FeeSummary.of(listOf(sent("2026-11-10T10:00:00Z", TokenAmount(BigInteger.ONE, 6))), clock))
    }

    @Test fun `fees too large to add up stop at the top instead of crashing`() {
        val big = TokenAmount(BigInteger.ONE.shiftLeft(255), Usdc.NATIVE_DECIMALS)
        val summary = FeeSummary.of(listOf(sent("2026-11-10T10:00:00Z", big), sent("2026-11-11T10:00:00Z", big)), clock)!!
        assertEquals(Abi.MAX_UINT256, summary.total.units)
        assertEquals(Abi.MAX_UINT256, summary.thisMonth.units)
    }
}
