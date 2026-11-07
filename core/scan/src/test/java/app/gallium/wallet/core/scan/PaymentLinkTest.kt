package app.gallium.wallet.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaymentLinkTest {

    private val to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val eurc = "0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"

    @Test
    fun acceptsEthereumPaymentLinks() {
        val native = "ethereum:$to@5042002?value=1000000000000000000"
        val token = "ethereum:$eurc@5042002/transfer?address=$to&uint256=2500000"
        assertEquals(native, PaymentLink.accept(native))
        assertEquals(token, PaymentLink.accept("  $token\n"))
        assertEquals("ETHEREUM:$to", PaymentLink.accept("ETHEREUM:$to"))
    }

    @Test
    fun ignoresEverythingElse() {
        assertNull(PaymentLink.accept(null))
        assertNull(PaymentLink.accept(""))
        assertNull(PaymentLink.accept(to)) // a bare address is not a link
        assertNull(PaymentLink.accept("https://example.com/pay?address=$to"))
        assertNull(PaymentLink.accept("trust://send?address=$to"))
        assertNull(PaymentLink.accept("ethereum:not-an-address"))
    }

    @Test
    fun ignoresHugeLinks() {
        assertNull(PaymentLink.accept("ethereum:$to?" + "a=b&".repeat(1000)))
    }

    @Test
    fun routeArgumentSurvivesRoundTrip() {
        val link = "ethereum:$eurc@5042002/transfer?address=$to&uint256=2500000"
        val arg = PaymentLink.toArg(link)
        assertEquals(true, arg.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertEquals(link, PaymentLink.fromArg(arg))
        assertNull(PaymentLink.fromArg("not base64 !!"))
    }
}
