package app.gallium.wallet.core.chain

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class FeesTest {

    @Test
    fun plainTransferAtTestnetGasPrice() {
        val fee = Fees.of(Fees.NATIVE_TRANSFER_GAS, BigInteger.valueOf(21_500_000_000))
        assertEquals(TokenAmount(BigInteger("451500000000000"), 18), fee) // $0.0004515
        assertEquals("\u200E< $0.01", DollarFormat.fee(fee))
    }

    @Test
    fun zeroGasPrice() {
        assertEquals("$0.00", DollarFormat.fee(Fees.of(Fees.NATIVE_TRANSFER_GAS, BigInteger.ZERO)))
    }
}
