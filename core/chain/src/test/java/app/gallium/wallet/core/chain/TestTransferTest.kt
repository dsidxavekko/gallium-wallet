package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TestTransferTest {

    private fun address(hex40: String) = EvmAddress.fromAnyCase("0x$hex40")

    private val own = address("f39fd6e51aad88f6f4ce6ab8827279cfffb92266")
    private val anna = address("70997970c51812dc3a010c7d01b50e0d17dc79c8")
    private val stranger = address("3c44cdddb6a900fa2b585dd299e03d12fa4293bc")

    private fun money(asset: Asset) = Money(EvmAddress.fromAnyCase("0x3600000000000000000000000000000000000000"), asset, asset.symbol, asset.parse("5"))

    private fun sent(to: EvmAddress, failed: Boolean = false) =
        Activity("0x01", 1, Activity.Kind.Sent(money(Asset.USDC), to), failed = failed)

    private fun received(from: EvmAddress) =
        Activity("0x02", 1, Activity.Kind.Received(money(Asset.USDC), from))

    @Test fun `test amount is exactly one whole unit of each asset`() {
        assertEquals(BigInteger.TEN.pow(18), TestTransfer.amount(Asset.USDC).units)
        assertEquals(BigInteger.valueOf(1_000_000), TestTransfer.amount(Asset.EURC).units)
        assertEquals(BigInteger.valueOf(1_000_000), TestTransfer.amount(Asset.USYC).units)
    }

    @Test fun `offer starts at fifty whole units`() {
        assertFalse(TestTransfer.offer(Asset.EURC, Asset.EURC.parse("49.999999")!!, recipientKnown = false))
        assertTrue(TestTransfer.offer(Asset.EURC, Asset.EURC.parse("50")!!, recipientKnown = false))
        assertFalse(TestTransfer.offer(Asset.USDC, Asset.USDC.parse("49.999999")!!, recipientKnown = false))
        assertTrue(TestTransfer.offer(Asset.USDC, Asset.USDC.parse("50")!!, recipientKnown = false))
        assertTrue(TestTransfer.offer(Asset.USYC, Asset.USYC.parse("1000")!!, recipientKnown = false))
    }

    @Test fun `no offer for a known recipient however big the amount`() {
        assertFalse(TestTransfer.offer(Asset.USDC, Asset.USDC.parse("100000")!!, recipientKnown = true))
    }

    @Test fun `rest is the exact difference`() {
        val rest = TestTransfer.rest(Asset.USDC.parse("100.25")!!, TestTransfer.amount(Asset.USDC))
        assertEquals(Asset.USDC.parse("99.25"), rest)
        assertEquals(Asset.EURC.parse("49"), TestTransfer.rest(Asset.EURC.parse("50")!!, TestTransfer.amount(Asset.EURC)))
    }

    @Test fun `rest never goes below zero`() {
        assertTrue(TestTransfer.rest(Asset.EURC.parse("0.5")!!, TestTransfer.amount(Asset.EURC)).isZero)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rest refuses mixed decimals`() {
        TestTransfer.rest(Asset.USDC.parse("5")!!, TestTransfer.amount(Asset.EURC))
    }

    @Test fun `own address, contacts and past recipients are known`() {
        assertTrue(TestTransfer.isKnown(own, own, emptyList(), emptyList()))
        assertTrue(TestTransfer.isKnown(anna, own, listOf(anna), emptyList()))
        assertTrue(TestTransfer.isKnown(anna, own, emptyList(), listOf(sent(anna))))
    }

    @Test fun `strangers, failed sends and senders are not known`() {
        assertFalse(TestTransfer.isKnown(stranger, own, listOf(anna), listOf(sent(anna))))
        assertFalse(TestTransfer.isKnown(anna, own, emptyList(), listOf(sent(anna, failed = true))))
        assertFalse(TestTransfer.isKnown(anna, own, emptyList(), listOf(received(anna))))
    }

    @Test fun `without history only contacts and the own address count`() {
        assertFalse(TestTransfer.isKnown(anna, own, emptyList(), null))
        // A payment that newer entries pushed out of the list still counts.
        assertTrue(TestTransfer.isKnown(anna, own, emptyList(), emptyList(), recipients = listOf(anna)))
        assertTrue(TestTransfer.isKnown(anna, own, listOf(anna), null))
    }
}
