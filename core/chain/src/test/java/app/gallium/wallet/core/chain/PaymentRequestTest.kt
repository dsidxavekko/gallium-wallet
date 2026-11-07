package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class PaymentRequestTest {

    private val me = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val network = ArcNetwork.TESTNET

    @Test
    fun usdcIsANativeTransferInEighteenDecimals() {
        assertEquals(
            "ethereum:0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266@5042002?value=25000000000000000000",
            PaymentRequest.uri(network, me, Asset.USDC, Asset.USDC.parse("25")!!),
        )
    }

    @Test
    fun smallestUsdcAmountIsWrittenAsAPlainInteger() {
        assertEquals(
            "ethereum:0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266@5042002?value=1000000000000",
            PaymentRequest.uri(network, me, Asset.USDC, Asset.USDC.parse("0.000001")!!),
        )
    }

    @Test
    fun tokensAreAnErc20TransferToTheOfficialContract() {
        assertEquals(
            "ethereum:0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a@5042002" +
                "/transfer?address=0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266&uint256=12500000",
            PaymentRequest.uri(network, me, Asset.EURC, Asset.EURC.parse("12.5")!!),
        )
        assertEquals(
            "ethereum:0xe9185F0c5F296Ed1797AaE4238D26CCaBEadb86C@5042002" +
                "/transfer?address=0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266&uint256=1",
            PaymentRequest.uri(network, me, Asset.USYC, Asset.USYC.parse("0.000001")!!),
        )
    }

    @Test
    fun largestAmountKeepsEveryDigit() {
        val max = TokenAmount(BigInteger.valueOf(2).pow(256) - BigInteger.ONE, 6)
        val uri = PaymentRequest.uri(network, me, Asset.EURC, max)
        assertEquals(true, uri.endsWith("uint256=${max.units}"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAZeroAmount() {
        PaymentRequest.uri(network, me, Asset.USDC, Asset.USDC.zero())
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAmountsInTheWrongUnits() {
        PaymentRequest.uri(network, me, Asset.EURC, Asset.USDC.parse("1")!!)
    }

    @Test
    fun mainnetRequestsUseTheMainnetChainAndContracts() {
        assertEquals(
            "ethereum:0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266@5042?value=1000000000000000000",
            PaymentRequest.uri(ArcNetwork.MAINNET, me, Asset.USDC, Asset.USDC.parse("1")!!),
        )
        assertEquals(
            "ethereum:0xbEf5f6d51CB62b58e6A8f77868681825C6fe21c1@5042" +
                "/transfer?address=0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266&uint256=1000000",
            PaymentRequest.uri(ArcNetwork.MAINNET, me, Asset.EURC, Asset.EURC.parse("1")!!),
        )
    }
}
