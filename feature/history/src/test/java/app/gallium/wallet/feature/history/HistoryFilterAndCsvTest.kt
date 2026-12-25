package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterAndCsvTest {
    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val shop = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val names = mapOf(anna to "Anna", shop to "=cmd, \"x\"")
    private fun usdc(cents: Long) = Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger.valueOf(cents * 10_000), 6))
    private val euros = Money(ArcNetwork.TESTNET.eurc, Asset.EURC, "EURC", TokenAmount(BigInteger("25000000"), 6))
    private val fake = Money(EvmAddress("0x742b2D045D430FE718B57046645Ba33295914b69"), null, "USDC", null)
    private val items = listOf(
        Activity("0x1", 1_793_448_000L, Activity.Kind.Sent(euros, anna), TokenAmount(BigInteger("1126475000000000"), 18)),
        Activity("0x2", 1_793_440_000L, Activity.Kind.Received(usdc(2_050), anna)),
        Activity("0x3", 1_793_430_000L, Activity.Kind.Sent(usdc(100), shop), failed = true),
        Activity("0x4", 1_793_420_000L, Activity.Kind.Received(fake, shop)),
    )

    private fun found(query: String = "", direction: HistoryFilter.Direction = HistoryFilter.Direction.All) =
        HistoryFilter(query, direction).apply(items, names).map { it.hash }

    @Test
    fun findsByNameAddressTokenAndAmount() {
        assertEquals(4, found().size)
        assertEquals(listOf("0x1", "0x2"), found("anna"))
        assertEquals(listOf("0x1", "0x2"), found("0x7099"))
        assertEquals(listOf("0x1"), found("eurc"))
        assertEquals(listOf("0x2"), found("20.5"))
        assertEquals(listOf("0x2"), found("  ANNA   20 "))
        assertEquals(emptyList<String>(), found("anna 999"))
        assertEquals(listOf("0x1", "0x3"), found(direction = HistoryFilter.Direction.Sent))
        assertEquals(listOf("0x2"), found("anna", HistoryFilter.Direction.Received))
    }

    @Test
    fun theTableIsExactAndHarmless() {
        val lines = HistoryCsv.build(items, names, ZoneId.of("UTC")).removePrefix("\uFEFF").trimEnd().split("\r\n")
        assertEquals("Date,Type,Amount,Currency,Name,Address,Network fee (USDC),Status,Transaction", lines[0])
        assertEquals("2026-10-31T12:00:00Z,Sent,25,EURC,Anna,${anna.checksummed},0.001126475,Done,0x1", lines[1])
        assertEquals("2026-10-31T09:46:40Z,Received,20.5,USDC,Anna,${anna.checksummed},,Done,0x2", lines[2])
        // A name that is a formula can't run, and its comma and quotes don't break the row.
        assertTrue(lines[3], ",\"'=cmd, \"\"x\"\"\"," in lines[3])
        assertTrue(lines[3].endsWith(",Failed,0x3"))
        // A stranger's token calling itself USDC is not money in the table.
        assertTrue(lines[4], "Unknown token 0x742b" in lines[4])
        assertEquals(5, lines.size)
    }
}
