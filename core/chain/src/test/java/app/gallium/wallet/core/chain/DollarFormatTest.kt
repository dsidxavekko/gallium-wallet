package app.gallium.wallet.core.chain

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class DollarFormatTest {

    private fun usdc6(text: String) = TokenAmount.parse(text, 6)!!
    private fun usdc18(units: String) = TokenAmount(BigInteger(units), 18)

    @Test
    fun balanceRoundsDown() {
        assertEquals("$0.00", DollarFormat.balance(usdc6("0")))
        assertEquals("$0.00", DollarFormat.balance(usdc6("0.009999")))
        assertEquals("$1.99", DollarFormat.balance(usdc6("1.999999")))
        assertEquals("$1,234,567.89", DollarFormat.balance(usdc6("1234567.891")))
        assertEquals("$31.02", DollarFormat.balance(usdc18("31029532151696765050")))
    }

    @Test
    fun feeRoundsUp() {
        assertEquals("$0.00", DollarFormat.fee(usdc6("0")))
        assertEquals("\u200E< $0.01", DollarFormat.fee(usdc18("451500000000000"))) // 21000 gas × 21.5 gwei
        assertEquals("$0.01", DollarFormat.fee(usdc6("0.01")))
        assertEquals("$0.02", DollarFormat.fee(usdc6("0.010001")))
        assertEquals("$1,000.00", DollarFormat.fee(usdc6("1000")))
    }

    @Test
    fun amountIsExactUpToSixDecimals() {
        assertEquals("$12.50", DollarFormat.amount(usdc6("12.5")))
        assertEquals("$0.000001", DollarFormat.amount(usdc6("0.000001")))
        assertEquals("$1,234.567891", DollarFormat.amount(usdc6("1234.567891")))
        assertEquals("$0.00", DollarFormat.amount(usdc6("0")))
        assertEquals("$31.029068", DollarFormat.amount(usdc18("31029068167721765050")))
        assertEquals("$0.00", DollarFormat.amount(usdc18("999999999999")))
    }
}
