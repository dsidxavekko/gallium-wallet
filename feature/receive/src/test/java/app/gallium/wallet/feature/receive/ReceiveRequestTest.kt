package app.gallium.wallet.feature.receive

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.amount.AmountKeys
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiveRequestTest {

    private val network = ArcNetwork.TESTNET
    private val me = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")

    private fun typed(keys: String, asset: Asset = Asset.USDC) =
        RequestEntry(asset, keys.fold("") { text, key -> AmountKeys.type(text, key) })

    @Test
    fun tapShowsTheRequestedAmountOrElseJustTheAddress() {
        val link = app.gallium.wallet.core.chain.PaymentRequest.addressUri(network, me)
        val plain = ReceiveUiState("Arc Testnet", me, addressLink = link)
        assertEquals("ethereum:0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266@5042002", plain.tapLink)
        val request = buildRequest(network, me, typed("25"))!!
        assertEquals(request.uri, plain.copy(request = request).tapLink)
        // Nothing to show until the address is known.
        assertNull(ReceiveUiState("Arc Testnet").tapLink)
    }

    @Test
    fun noAmountUntilThereIsANonZeroNumber() {
        assertNull(typed("").amount())
        assertNull(typed("0").amount())
        assertNull(typed("0.").amount())
        assertNull(typed("0.00").amount())
        assertEquals(Asset.USDC.parse("5"), typed("5.").amount())
        assertEquals(Asset.EURC.parse("12.5"), typed("12.5", Asset.EURC).amount())
    }

    @Test
    fun buildsALinkAndAQrForTheAmount() {
        val request = buildRequest(network, me, typed("25"))!!
        assertEquals(Asset.USDC, request.asset)
        assertEquals(Asset.USDC.parse("25"), request.amount)
        assertEquals(
            "ethereum:0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266@5042002?value=25000000000000000000",
            request.uri,
        )
        assertEquals("$25.00", request.label)
        assertNotNull(request.qr)
    }

    @Test
    fun tokenRequestsGoToTheOfficialContract() {
        val request = buildRequest(network, me, typed("0.5", Asset.EURC))!!
        assertEquals(TokenAmount(BigInteger("500000"), 6), request.amount)
        assertEquals(true, request.uri.startsWith("ethereum:${network.eurc.checksummed}@5042002/transfer?address="))
        assertEquals("€0.50", request.label)
    }

    @Test
    fun noRequestWithoutAnAmount() {
        assertNull(buildRequest(network, me, typed("")))
        assertNull(buildRequest(network, me, typed("0.")))
    }

    @Test
    fun theLinkReadsBackAsTheSameAmount() {
        // The code a friend scans must ask for exactly what was typed — down to the smallest unit.
        val request = buildRequest(network, me, typed("0.000001", Asset.USYC))!!
        assertEquals(BigInteger.ONE, request.amount.units)
        assertEquals(true, request.uri.endsWith("uint256=1"))
    }
}
