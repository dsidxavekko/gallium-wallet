package app.gallium.wallet.feature.split

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.BillShare
import app.gallium.wallet.core.data.SharePaid
import app.gallium.wallet.core.data.SplitBill
import org.junit.Assert.assertEquals
import org.junit.Test

class PaidProgressTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")

    private fun bill(shares: List<BillShare>) =
        SplitBill("b1", 5042002, Asset.USDC, Asset.USDC.parse("20")!!, 0, shares)

    @Test
    fun aBillWithoutSharesIsDoneInsteadOfNaN() {
        assertEquals(1f, paidProgress(bill(emptyList())), 0f)
    }

    @Test
    fun countsThePaidShares() {
        val ten = Asset.USDC.parse("10")!!
        val half = bill(listOf(BillShare(anna, "Anna", ten, SharePaid.ByHand), BillShare(bob, "Bob", ten)))
        assertEquals(0.5f, paidProgress(half), 0f)
    }
}
