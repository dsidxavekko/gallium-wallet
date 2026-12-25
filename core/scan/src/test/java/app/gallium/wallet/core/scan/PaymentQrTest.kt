package app.gallium.wallet.core.scan

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.PaymentRequest
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentQrTest {

    private val to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val usdc = "0x3600000000000000000000000000000000000000"
    private fun units(p: ScannedPayment?) = p?.amount?.units

    @Test
    fun theLinkForAnyAmountOpensSendWithTheAddress() {
        // What "Tap phones together" shows when no amount was asked for.
        val link = PaymentRequest.addressUri(ArcNetwork.TESTNET, EvmAddress(to))
        assertEquals("ethereum:$to@5042002", link)
        assertEquals(link, PaymentLink.accept(link))
        val parsed = PaymentQr.parse(link)!!
        assertEquals(to, parsed.address)
        assertNull(parsed.amount)
    }

    @Test
    fun bareAddress() {
        assertEquals(ScannedPayment(to), PaymentQr.parse(to))
        assertEquals(ScannedPayment(to), PaymentQr.parse("  $to\n"))
    }

    @Test
    fun eip681PlainPayment() {
        val p = PaymentQr.parse("ethereum:$to@5042002?value=1.5e18")!!
        assertEquals(to, p.address)
        assertEquals(5_042_002L, p.chainId)
        assertEquals(BigInteger("1500000000000000000"), units(p))
        assertEquals(ScannedPayment(to), PaymentQr.parse("ethereum:$to"))
        assertEquals(to, PaymentQr.parse("ethereum:pay-$to@5042002")!!.address)
        assertEquals(to, PaymentQr.parse("ETHEREUM:$to")!!.address)
    }

    /** The bug this replaces: the first address of an ERC-20 transfer link is the TOKEN, not the recipient. */
    @Test
    fun eip681Erc20TransferUsesTheRecipientParameter() {
        val p = PaymentQr.parse("ethereum:$usdc@5042002/transfer?address=$to&uint256=2500000")!!
        assertEquals(to, p.address)
        assertEquals(BigInteger("2500000000000000000"), units(p))
        assertEquals(false, p.otherToken)
    }

    @Test
    fun otherTokenOrChainIsFlagged() {
        val mainnetUsdc = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        val p = PaymentQr.parse("ethereum:$mainnetUsdc@1/transfer?address=$to&uint256=1000000")!!
        assertEquals(to, p.address)
        assertEquals(1L, p.chainId)
        assertTrue(p.otherToken)
        assertNull(p.amount)
        assertEquals(mainnetUsdc, p.token)
        assertEquals(BigInteger("1000000"), p.tokenUnits)
    }

    @Test
    fun eurcTransferKeepsTheTokenAndItsUnits() {
        val eurc = "0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"
        val p = PaymentQr.parse("ethereum:$eurc@5042002/transfer?address=$to&uint256=25000000")!!
        assertEquals(to, p.address)
        assertTrue(p.otherToken)
        assertEquals(eurc, p.token)
        assertEquals(BigInteger("25000000"), p.tokenUnits)
    }

    @Test
    fun trustWalletLinks() {
        val p = PaymentQr.parse("https://link.trustwallet.com/send?address=$to&amount=1.25")!!
        assertEquals(to, p.address)
        assertEquals(BigInteger("1250000000000000000"), units(p))
        assertEquals(to, PaymentQr.parse("trust://send?asset=c60&address=$to&amount=3")!!.address)
    }

    @Test
    fun aWalletLinkNamingAnotherAssetCarriesNoAmount() {
        val token = "0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"
        assertEquals(null, PaymentQr.parse("https://link.trustwallet.com/send?asset=c60_t$token&address=$to&amount=1.25")!!.amount)
        assertEquals(null, PaymentQr.parse("https://example.com/pay?token=$token&address=$to&amount=5")!!.amount)
    }

    /** `asset=c60` is ETH: half an ether must not turn into fifty cents. */
    @Test
    fun anotherCoinsAmountIsNotDollars() {
        assertNull(PaymentQr.parse("https://link.trustwallet.com/send?asset=c60&address=$to&amount=0.5")!!.amount)
        assertNull(PaymentQr.parse("trust://send?asset=c60&address=$to&amount=0.5")!!.amount)
    }

    /** A transaction link or a bare hash holds no address: its first 40 characters must not be taken for one. */
    @Test
    fun aTransactionHashIsNotAnAddress() {
        val hash = "0x" + "4c5e".repeat(16)
        assertNull(PaymentQr.parse(hash))
        assertNull(PaymentQr.parse("https://explorer.arc.io/tx/$hash"))
        assertNull(PaymentQr.parse("tx: $hash."))
        assertNull(PaymentQr.parse("${to}00"))
        assertEquals(to, PaymentQr.parse("https://explorer.arc.io/address/$to")!!.address)
    }

    @Test
    fun onlyACodeThatNamesDollarsSaysSo() {
        assertTrue(PaymentQr.parse("ethereum:$usdc@5042002/transfer?address=$to")!!.namesUsdc)
        assertEquals(false, PaymentQr.parse("ethereum:$to@5042002")!!.namesUsdc)
    }

    @Test
    fun metamaskLink() {
        val p = PaymentQr.parse("https://metamask.app.link/send/$to@5042002?value=1e18")!!
        assertEquals(to, p.address)
        assertEquals(BigInteger.TEN.pow(18), units(p))
    }

    @Test
    fun caip10() = assertEquals(ScannedPayment(to, chainId = 5_042_002), PaymentQr.parse("eip155:5042002:$to"))

    @Test
    fun textWithOneAddress() = assertEquals(to, PaymentQr.parse("Please pay $to, thanks!")!!.address)

    @Test
    fun ambiguousOrMissing() {
        assertNull(PaymentQr.parse("0x${"1".repeat(40)} or 0x${"2".repeat(40)}"))
        assertNull(PaymentQr.parse("https://example.com"))
        assertNull(PaymentQr.parse("bitcoin:1BoatSLRHtKNngkdXEeobR76b53LETtpyT"))
        assertNull(PaymentQr.parse(""))
        // A contract call that isn't a transfer is not a payment address.
        assertNull(PaymentQr.parse("ethereum:$usdc@5042002/approve?address=$to&uint256=1"))
    }

    @Test
    fun badAmountsAreDropped() {
        assertNull(PaymentQr.parse("ethereum:$to?value=0.5")!!.amount) // not whole base units
        assertNull(PaymentQr.parse("ethereum:$to?value=-1")!!.amount)
        assertNull(PaymentQr.parse("ethereum:$to?value=abc")!!.amount)
        assertNull(PaymentQr.parse("https://link.trustwallet.com/send?address=$to&amount=0.0000001")!!.amount)
    }

    /** Tiny exponents used to make the parser compute 10^20000000 and freeze the app (ANR) on a crafted link. */
    @Test(timeout = 2_000)
    fun tinyExponentsAreRefusedAtOnce() {
        for (value in listOf("1e-20000000", "1e-2147483647", "1e20000000", "1e2147483647", "1.5e-999999999")) {
            val p = PaymentQr.parse("ethereum:$to@5042002?value=$value")!!
            assertEquals(to, p.address)
            assertNull(value, p.amount)
        }
        assertNull(PaymentQr.parse("ethereum:$usdc@5042002/transfer?address=$to&uint256=1e-20000000")!!.amount)
    }

    @Test
    fun exponentFormsThatAreWholeNumbersStillWork() {
        assertEquals(BigInteger.valueOf(5), units(PaymentQr.parse("ethereum:$to?value=0.5e1")))
        assertEquals(BigInteger.valueOf(150), units(PaymentQr.parse("ethereum:$to?value=1.50e2")))
        assertEquals(BigInteger.TEN.pow(18) * BigInteger.valueOf(15) / BigInteger.TEN, units(PaymentQr.parse("ethereum:$to?value=1.5e18")))
    }

    /** A payment URI that was refused is not read again as "text with one address": that address is a contract. */
    @Test
    fun refusedPaymentUrisDoNotFallBackToTheirAddress() {
        assertNull(PaymentQr.parse("ethereum:$usdc@5042002/transfer?uint256=1"))
        assertNull(PaymentQr.parse("ethereum:$usdc@5042002/approve?address=$to&uint256=1"))
        assertNull(PaymentQr.parse("https://metamask.app.link/send/$usdc@5042002/approve?address=$to"))
        assertNull(PaymentQr.parse("eip155:abc:$to"))
    }

    @Test
    fun unreadableChainIdIsRefusedNotIgnored() {
        assertNull(PaymentQr.parse("ethereum:$to@arc?value=1"))
        assertNull(PaymentQr.parse("ethereum:$to@-5?value=1"))
        assertEquals(5_042_002L, PaymentQr.parse("ethereum:$to@5042002")!!.chainId)
        assertNull(PaymentQr.parse("ethereum:$to")!!.chainId)
    }

    /** A crafted code with an amount beyond uint256 must give the address without an amount, never crash. */
    @Test
    fun valueBeyondUint256IsDropped() {
        val twoTo256 = BigInteger.ONE.shiftLeft(256)
        val p = PaymentQr.parse("ethereum:$to@5042002?value=$twoTo256")!!
        assertEquals(to, p.address)
        assertNull(p.amount)
        val max = twoTo256 - BigInteger.ONE
        assertEquals(max, units(PaymentQr.parse("ethereum:$to?value=$max")))
    }

    @Test
    fun hugeUsdcTransferUnitsAreDropped() {
        val p = PaymentQr.parse("ethereum:$usdc@5042002/transfer?address=$to&uint256=1e70")!!
        assertEquals(to, p.address)
        assertNull(p.amount)
    }

    /** Fits in uint256 as 6-decimal units, but not once scaled ×10¹² to native USDC. */
    @Test
    fun usdcTransferOverflowingNativeScaleIsDropped() {
        val units = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE).divide(BigInteger.TEN.pow(6))
        val p = PaymentQr.parse("ethereum:$usdc@5042002/transfer?address=$to&uint256=$units")!!
        assertEquals(to, p.address)
        assertNull(p.amount)
    }

    @Test
    fun hugeWalletLinkAmountIsDropped() {
        val huge = "9".repeat(75)
        val p = PaymentQr.parse("https://link.trustwallet.com/send?address=$to&amount=$huge")!!
        assertEquals(to, p.address)
        assertNull(p.amount)
    }

    @Test
    fun hugeOtherTokenUnitsAreDropped() {
        val eurc = "0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a"
        val p = PaymentQr.parse("ethereum:$eurc@5042002/transfer?address=$to&uint256=${BigInteger.ONE.shiftLeft(256)}")!!
        assertEquals(to, p.address)
        assertTrue(p.otherToken)
        assertEquals(eurc, p.token)
        assertNull(p.tokenUnits)
    }

    @Test
    fun ourOwnPaymentRequestsReadBackExactly() {
        val network = ArcNetwork.TESTNET
        val me = EvmAddress(to)

        val usdcAmount = Asset.USDC.parse("25.5")!!
        val usdcRead = PaymentQr.parse(PaymentRequest.uri(network, me, Asset.USDC, usdcAmount))!!
        assertEquals(to, usdcRead.address)
        assertEquals(network.chainId, usdcRead.chainId)
        assertEquals(usdcAmount, usdcRead.amount)
        assertEquals(false, usdcRead.otherToken)

        for (asset in listOf(Asset.EURC, Asset.USYC)) {
            val amount = asset.parse("0.000001")!!
            val read = PaymentQr.parse(PaymentRequest.uri(network, me, asset, amount))!!
            assertEquals(to, read.address)
            assertEquals(network.chainId, read.chainId)
            assertEquals(network.tokenOf(asset).checksummed, read.token)
            assertEquals(amount.units, read.tokenUnits)
        }
    }

    @Test
    fun mainnetLinksReadLikeTestnetOnes() {
        val me = EvmAddress(to)
        val mainnet = ArcNetwork.MAINNET

        val usdc = Asset.USDC.parse("12.5")!!
        val native = PaymentQr.parse(PaymentRequest.uri(mainnet, me, Asset.USDC, usdc))!!
        assertEquals(5_042L, native.chainId)
        assertEquals(usdc, native.amount)

        // USDC in its ERC-20 form on mainnet is still USDC, not "another token".
        val erc20 = PaymentQr.parse("ethereum:$usdc20@5042/transfer?address=$to&uint256=2500000")!!
        assertEquals(false, erc20.otherToken)
        assertEquals(BigInteger("2500000000000000000"), erc20.amount?.units)

        val eurc = Asset.EURC.parse("3")!!
        val token = PaymentQr.parse(PaymentRequest.uri(mainnet, me, Asset.EURC, eurc))!!
        assertEquals(mainnet.eurc.checksummed, token.token)
        assertEquals(eurc.units, token.tokenUnits)
    }

    private val usdc20 = "0x3600000000000000000000000000000000000000"

    /** The amount is dropped, and Send warns: the link wasn't made for Arc's dollars. */
    @Test
    fun aWalletLinkForAnotherCoinIsMarked() {
        val token = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        for (asset in listOf("asset=c60", "asset=c60_t$token", "token=$token", "currency=ETH")) {
            val payment = PaymentQr.parse("https://link.trustwallet.com/send?$asset&address=$to&amount=1")!!
            assertEquals(asset, true, payment.otherToken)
            assertNull(asset, payment.amount)
        }
        assertEquals(token, PaymentQr.parse("trust://send?asset=c60_t$token&address=$to")!!.token)
    }

    @Test
    fun aWalletLinkForDollarsOrEurosIsNot() {
        for (asset in listOf("", "asset=USDC&", "currency=usd&", "token=0x3600000000000000000000000000000000000000&")) {
            assertEquals(asset, false, PaymentQr.parse("https://pay.example/send?${asset}address=$to")!!.otherToken)
        }
    }
}
