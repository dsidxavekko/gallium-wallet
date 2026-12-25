package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplitBillTitleTest {
    private val anna = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val ten = Asset.USDC.parse("10")!!
    private val bill = SplitBill("b1", 5042, Asset.USDC, ten, 9, listOf(BillShare(anna, "Anna", ten)), title = "Піца в п'ятницю")

    @Test fun theNameIsKept() = assertEquals(listOf(bill), SplitBillCodec.decode(SplitBillCodec.encode(listOf(bill))))

    @Test
    fun billsFromBeforeNamesStillOpen() {
        val saved = SplitBillCodec.encode(listOf(bill.copy(title = null))).decodeToString()
        assertEquals(6, saved.lineSequence().first().split(' ').size)
        assertNull(SplitBillCodec.decode(saved.encodeToByteArray()).single().title)
    }

    @Test
    fun aDamagedNameCostsOnlyTheName() {
        val saved = SplitBillCodec.encode(listOf(bill.copy(title = null))).decodeToString().replaceFirst("\n", " ***\n")
        assertEquals(bill.copy(title = null), SplitBillCodec.decode(saved.encodeToByteArray()).single())
    }
}
