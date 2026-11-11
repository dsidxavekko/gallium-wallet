package app.gallium.wallet.core.chain

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BillSplitTest {

    private fun usd(text: String) = Asset.USDC.parse(text)!!
    private fun eur(text: String) = Asset.EURC.parse(text)!!

    @Test
    fun equalSplitWithMe() {
        val parts = BillSplit.split(usd("40"), listOf(null, null, null), includeMe = true)!!
        assertEquals(listOf(usd("10"), usd("10"), usd("10")), parts.friends)
        assertEquals(usd("10"), parts.mine)
    }

    @Test
    fun equalSplitWithoutMe() {
        val parts = BillSplit.split(usd("30"), listOf(null, null, null), includeMe = false)!!
        assertEquals(listOf(usd("10"), usd("10"), usd("10")), parts.friends)
        assertEquals(usd("0"), parts.mine)
    }

    @Test
    fun centsThatDoNotDivideStayWithMe() {
        // $10 / 3 = $3.33 each, the last cent is mine.
        val parts = BillSplit.split(usd("10"), listOf(null, null), includeMe = true)!!
        assertEquals(listOf(usd("3.33"), usd("3.33")), parts.friends)
        assertEquals(usd("3.34"), parts.mine)

        val alone = BillSplit.split(usd("10"), listOf(null, null, null), includeMe = false)!!
        assertEquals(listOf(usd("3.33"), usd("3.33"), usd("3.33")), alone.friends)
        assertEquals(usd("0.01"), alone.mine)
    }

    @Test
    fun partsAlwaysAddUpToTheTotal() {
        for (people in 1..12) {
            for (total in listOf("0.05", "1", "9.99", "100", "1234.567891")) {
                for (includeMe in listOf(true, false)) {
                    val parts = BillSplit.split(eur(total), List(people) { null }, includeMe) ?: continue
                    val sum = parts.friends.fold(parts.mine.units) { acc, amount -> acc + amount.units }
                    assertEquals("$total / $people", eur(total).units, sum)
                    // Nobody is asked for a fraction of a cent.
                    parts.friends.forEach { assertEquals(BigInteger.ZERO, it.units.mod(BigInteger.valueOf(10_000))) }
                }
            }
        }
    }

    @Test
    fun typedAmountsAreKeptAndTheRestIsShared() {
        // Anna had the steak: $20. The other $20 is split between Bob and me.
        val parts = BillSplit.split(usd("40"), listOf(usd("20"), null), includeMe = true)!!
        assertEquals(listOf(usd("20"), usd("10")), parts.friends)
        assertEquals(usd("10"), parts.mine)
    }

    @Test
    fun allTypedLeavesTheRestToMe() {
        val parts = BillSplit.split(usd("40"), listOf(usd("12.5"), usd("7.25")), includeMe = false)!!
        assertEquals(listOf(usd("12.5"), usd("7.25")), parts.friends)
        assertEquals(usd("20.25"), parts.mine)
    }

    @Test
    fun typedAmountsKeepTheirSixDecimals() {
        val parts = BillSplit.split(eur("1"), listOf(eur("0.333333")), includeMe = false)!!
        assertEquals(listOf(eur("0.333333")), parts.friends)
        assertEquals(eur("0.666667"), parts.mine)
    }

    @Test
    fun cannotAskForMoreThanTheTotal() {
        assertNull(BillSplit.split(usd("40"), listOf(usd("30"), usd("10.01")), includeMe = false))
    }

    @Test
    fun cannotAskSomebodyForNothing() {
        // Two cents between five people is less than a cent each.
        assertNull(BillSplit.split(usd("0.02"), List(5) { null }, includeMe = false))
        // The typed amounts already cover the bill: nothing is left for Bob.
        assertNull(BillSplit.split(usd("40"), listOf(usd("40"), null), includeMe = false))
        assertNull(BillSplit.split(usd("40"), listOf(usd("0")), includeMe = false))
    }

    @Test
    fun needsPeopleAndAnAmount() {
        assertNull(BillSplit.split(usd("40"), emptyList(), includeMe = true))
        assertNull(BillSplit.split(usd("0"), listOf(null), includeMe = true))
    }

    @Test
    fun amountsOfAnotherAssetAreRefused() {
        // 6-decimal euros typed into an 18-decimal dollar bill would be a silent 10^12 mistake.
        assertNull(BillSplit.split(usd("40"), listOf(eur("10")), includeMe = false))
    }

    @Test
    fun aTypedAmountMayTakeTheWholeBill() {
        val parts = BillSplit.split(usd("40"), listOf(usd("40")), includeMe = true)!!
        assertEquals(listOf(usd("40")), parts.friends)
        assertEquals(usd("0"), parts.mine)
    }
}
