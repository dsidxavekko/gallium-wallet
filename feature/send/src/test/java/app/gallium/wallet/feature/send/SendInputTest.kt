package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.TokenAmount
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendInputTest {

    private val address = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"

    @Test
    fun scannedBareAddress() {
        assertEquals(address, addressFromScan(address))
        assertEquals(address, addressFromScan("  $address\n"))
    }

    @Test
    fun scannedPaymentLinks() {
        assertEquals(address, addressFromScan("ethereum:$address"))
        assertEquals(address, addressFromScan("ethereum:$address@5042002"))
        assertEquals(address, addressFromScan("ethereum:pay-$address@5042002?value=1e18"))
        assertEquals(address, addressFromScan("ETHEREUM:$address"))
    }

    @Test
    fun scannedJunk() {
        assertNull(addressFromScan("https://example.com"))
        assertNull(addressFromScan("ethereum:0x123"))
        assertNull(addressFromScan(""))
        assertNull(addressFromScan("bitcoin:1BoatSLRHtKNngkdXEeobR76b53LETtpyT"))
    }

    @Test
    fun parsesDollarsIntoNativeUsdc() {
        assertEquals(BigInteger("12500000000000000000"), parseDollars("12.5")!!.units)
        assertEquals(BigInteger("12500000000000000000"), parseDollars("$12.50")!!.units)
        assertEquals(BigInteger("12500000000000000000"), parseDollars("12,5")!!.units)
        assertEquals(BigInteger("1000000000000"), parseDollars("0.000001")!!.units)
        assertEquals(18, parseDollars("1")!!.decimals)
    }

    @Test
    fun rejectsWhatIsntAnAmount() {
        listOf("", "$", "abc", "1.2.3", "-5", "0.0000001", "1e3", "1 000").forEach { assertNull(it, parseDollars(it)) }
    }

    @Test
    fun maxAmountTextRoundsDown() {
        val native = TokenAmount(BigInteger("31029068167721765050"), 18)
        assertEquals("31.029068", dollarsText(native))
        assertEquals("2", dollarsText(TokenAmount(BigInteger("2000000000000000000"), 18)))
        assertEquals("0", dollarsText(TokenAmount(BigInteger("999999999999"), 18)))
    }
}
