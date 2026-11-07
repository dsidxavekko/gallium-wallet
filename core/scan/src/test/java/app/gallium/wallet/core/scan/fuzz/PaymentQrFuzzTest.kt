package app.gallium.wallet.core.scan.fuzz

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.PaymentRequest
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.fuzz.Fuzz
import app.gallium.wallet.core.scan.PaymentLink
import app.gallium.wallet.core.scan.PaymentQr
import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QR codes and `ethereum:` links come from strangers. Reading one must never crash, and must never invent a
 * recipient: the address Send fills in has to be written in the code.
 */
class PaymentQrFuzzTest {

    private val networks = ArcNetwork.ALL
    private val limit = BigInteger.ONE.shiftLeft(256)

    private fun address(random: Random) = EvmAddress.fromAnyCase(Hex.encode(random.nextBytes(20)))

    private fun validCodes(random: Random): List<String> {
        val to = address(random)
        val token = address(random)
        val network = Fuzz.pick(random, networks)
        val units = Fuzz.uint256(random)
        return listOf(
            to.checksummed,
            "ethereum:${to.checksummed}",
            "ethereum:pay-${to.checksummed}@${network.chainId}?value=$units",
            "ethereum:${token.checksummed}@${network.chainId}/transfer?address=${to.checksummed}&uint256=$units",
            "eip155:${network.chainId}:${to.checksummed}",
            "https://link.trustwallet.com/send?address=${to.checksummed}&amount=1.5",
            "https://metamask.app.link/send/${to.checksummed}@${network.chainId}?value=$units",
            "pay me at ${to.checksummed} please",
        )
    }

    @Test
    fun anyTextIsReadWithoutCrashing() = Fuzz.run("payment-qr-random") { random ->
        PaymentQr.parse(Fuzz.text(random, 200))
        PaymentQr.parse(Fuzz.text(random, 200, "0123456789abcdefx:/?&=@%.+"))
    }

    @Test
    fun brokenCodesNeverInventARecipient() = Fuzz.run("payment-qr-mutated") { random ->
        val code = Fuzz.mutate(random, Fuzz.pick(random, validCodes(random)))
        val payment = PaymentQr.parse(code) ?: return@run
        // Percent-escapes could legitimately spell an address out; without them it must be written there verbatim.
        if ('%' !in code) {
            assertTrue("recipient ${payment.address} is not in: $code", code.contains(payment.address, ignoreCase = true))
        }
        assertTrue(payment.address.matches(Regex("0x[0-9a-fA-F]{40}")))
        payment.token?.let { assertTrue(it.matches(Regex("0x[0-9a-fA-F]{40}"))) }
        payment.tokenUnits?.let { assertTrue(it.signum() >= 0 && it < limit) }
    }

    @Test
    fun aPaymentRequestAlwaysReadsBackAsItWasWritten() = Fuzz.run("payment-request-roundtrip") { random ->
        val network = Fuzz.pick(random, networks)
        val recipient = address(random)
        val asset = Fuzz.pick(random, Asset.entries)
        val units = Fuzz.uint256(random).let { if (it.signum() == 0) BigInteger.ONE else it }
        val amount = TokenAmount(units, asset.decimals)
        val read = checkNotNull(PaymentQr.parse(PaymentRequest.uri(network, recipient, asset, amount)))
        assertEquals(network.chainId, read.chainId)
        if (asset == Asset.USDC) {
            assertEquals(recipient.checksummed, read.address)
            assertEquals(amount, read.amount)
        } else {
            assertEquals(recipient.checksummed, read.address)
            assertEquals(network.tokenOf(asset).checksummed, read.token)
            assertEquals(units, read.tokenUnits)
        }
    }

    @Test
    fun twoDifferentAddressesInPlainTextAreNotGuessedBetween() = Fuzz.run("payment-qr-two-addresses") { random ->
        val first = address(random)
        val second = address(random)
        assertNull(PaymentQr.parse("send to ${first.checksummed} not ${second.checksummed}"))
    }

    @Test
    fun onlyReadablePaymentLinksAreAccepted() = Fuzz.run("payment-link-accept") { random ->
        val raw = if (random.nextBoolean()) Fuzz.mutate(random, Fuzz.pick(random, validCodes(random))) else Fuzz.text(random, 3000)
        val accepted = PaymentLink.accept(raw) ?: return@run
        assertTrue(accepted.startsWith("ethereum:", ignoreCase = true))
        assertTrue(accepted.length <= 2048)
        assertNotNull(PaymentQr.parse(accepted))
    }

    @Test
    fun aLinkSurvivesTheTripThroughANavigationRoute() = Fuzz.run("payment-link-arg") { random ->
        // Lone surrogates can't be written as UTF-8 at all; real links never have them.
        val link = Fuzz.text(random, 300).filter { !it.isSurrogate() }
        val arg = PaymentLink.toArg(link)
        assertTrue("route syntax in $arg", arg.none { it in "?&/=+ " })
        assertEquals(link, PaymentLink.fromArg(arg))
    }

    @Test
    fun aGarbledRouteArgumentIsRefusedNotCrashed() = Fuzz.run("payment-link-bad-arg") { random ->
        PaymentLink.fromArg(Fuzz.text(random, 100))
    }
}
