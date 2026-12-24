package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingMoneyTest {

    private fun balances(usdc: String = "0", eurc: String = "0", usyc: String = "0") = mapOf(
        Asset.USDC to checkNotNull(Asset.USDC.parse(usdc)),
        Asset.EURC to checkNotNull(Asset.EURC.parse(eurc)),
        Asset.USYC to checkNotNull(Asset.USYC.parse(usyc)),
    )

    @Test
    fun theFirstLookReportsNothing() {
        assertTrue(IncomingMoney.detect(null, balances(usdc = "500")).isEmpty())
    }

    @Test
    fun reportsExactlyHowMuchGrew() {
        val found = IncomingMoney.detect(balances(usdc = "10.5", eurc = "2"), balances(usdc = "13.25", eurc = "2"))
        assertEquals(listOf(Received(Asset.USDC, checkNotNull(Asset.USDC.parse("2.75")))), found)
    }

    @Test
    fun reportsEveryAssetThatGrew() {
        val found = IncomingMoney.detect(balances(), balances(usdc = "1", eurc = "2", usyc = "3"))
        assertEquals(listOf(Asset.USDC, Asset.EURC, Asset.USYC), found.map { it.asset })
    }

    @Test
    fun aSmallerBalanceIsNotNews() {
        assertTrue(IncomingMoney.detect(balances(usdc = "10", eurc = "5"), balances(usdc = "9.99", eurc = "5")).isEmpty())
    }

    @Test
    fun dustBelowOneCentIsIgnored() {
        // Address-poisoning senders drop fractions of a cent to get into the history.
        assertTrue(IncomingMoney.detect(balances(usdc = "10"), balances(usdc = "10.009999")).isEmpty())
        assertEquals(1, IncomingMoney.detect(balances(usdc = "10"), balances(usdc = "10.01")).size)
        assertTrue(IncomingMoney.detect(balances(eurc = "1"), balances(eurc = "1.000001")).isEmpty())
    }

    @Test
    fun theNativeUsdcBalanceIsComparedInItsOwnEighteenDecimals() {
        val found = IncomingMoney.detect(balances(usdc = "1"), balances(usdc = "1.5"))
        assertEquals(Asset.USDC.decimals, found.single().amount.decimals)
        assertEquals("0.5", found.single().amount.toBigDecimal().stripTrailingZeros().toPlainString())
    }

    @Test
    fun anAssetMissingBeforeCountsAsZero() {
        val found = IncomingMoney.detect(mapOf(Asset.USDC to Asset.USDC.zero()), balances(eurc = "4"))
        assertEquals(Asset.EURC, found.single().asset)
    }

    @Test
    fun aNetworkFeeAloneDoesNotMakeIncomingEurosLookLikeASwap() {
        val look = IncomingMoney.look(balances(usdc = "50", eurc = "0"), appSentSince = true, balances(usdc = "49.999", eurc = "20"))
        assertEquals(Asset.EURC, look.received.single().asset)
    }

    @Test
    fun aPaymentOfAnotherSizeDoesNotExplainIncomingDollarsAsASwap() {
        val look = IncomingMoney.look(balances(usdc = "50", eurc = "20"), appSentSince = true, balances(usdc = "150", eurc = "10"))
        assertEquals(Asset.USDC, look.received.single().asset)
    }

    @Test
    fun aSwapIntoDollarsStaysQuiet() {
        val look = IncomingMoney.look(balances(usdc = "1", eurc = "20"), appSentSince = true, balances(usdc = "12.5", eurc = "10"))
        assertTrue(look.received.isEmpty())
    }

    // The watcher that applies these rules is tested in WalletWatcherTest.

    // --- storage format ---

    @Test
    fun storedBalancesRoundTrip() {
        val original = balances(usdc = "1234.567891", eurc = "0.01")
        assertEquals(original, DataStoreIncomingStore.decode(DataStoreIncomingStore.encode(original)))
    }

    @Test
    fun damagedStoredBalancesAreDroppedNotGuessed() {
        for (bad in listOf("USDC", "USDC:abc", "NOPE:1", "USDC:-5", "USDC:1,EURC", "USDC:1,,EURC:2")) {
            assertNull(bad, DataStoreIncomingStore.decode(bad))
        }
    }
}
