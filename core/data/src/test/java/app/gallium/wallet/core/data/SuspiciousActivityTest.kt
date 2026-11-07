package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuspiciousActivityTest {

    private val usdcToken = EvmAddress("0x3600000000000000000000000000000000000000")
    private val eurcToken = EvmAddress("0x89B50855Aa3bE2F677cD6303Cec089B5F319D72a")
    private val shop = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val thief = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")

    private fun balances(usdc: String = "100", eurc: String = "50", usyc: String = "0") = mapOf(
        Asset.USDC to checkNotNull(Asset.USDC.parse(usdc)),
        Asset.EURC to checkNotNull(Asset.EURC.parse(eurc)),
        Asset.USYC to checkNotNull(Asset.USYC.parse(usyc)),
    )

    private fun before(
        balances: Map<Asset, TokenAmount>? = balances(),
        nonce: Long? = 7,
        ownSent: Long = 3,
        permissions: Set<PermissionKey>? = emptySet(),
    ) = WatchBaseline(balances, nonce?.let(BigInteger::valueOf), ownSent, permissions)

    private fun now(
        balances: Map<Asset, TokenAmount> = balances(),
        nonce: Long = 7,
        ownSent: Long = 3,
        permissions: Set<PermissionKey>? = emptySet(),
    ) = WatchLook(balances, BigInteger.valueOf(nonce), ownSent, permissions)

    private fun detect(before: WatchBaseline?, now: WatchLook, appUsed: Boolean = false) =
        SuspiciousActivity.detect(before, now, appUsed)

    // --- the first look ---

    @Test
    fun theFirstLookReportsNothing() {
        assertTrue(detect(null, now(balances("0"), nonce = 50, permissions = setOf(PermissionKey(usdcToken, thief, true)))).isEmpty())
    }

    @Test
    fun aQuietWalletReportsNothing() {
        assertTrue(detect(before(), now()).isEmpty())
    }

    // --- a transaction this app didn't send ---

    @Test
    fun aTransactionFromElsewhereIsReported() {
        assertEquals(listOf(Suspicion.UnknownTransaction), detect(before(), now(nonce = 8)))
    }

    @Test
    fun theAppsOwnPaymentsAreNotReported() {
        // Two payments went out from this app, and the wallet's count grew by two.
        assertTrue(detect(before(), now(nonce = 9, ownSent = 5)).isEmpty())
    }

    @Test
    fun aTransactionFromElsewhereIsFoundEvenNextToTheAppsOwnPayment() {
        // The count grew by two, but this app only sent one: the other came from elsewhere.
        assertEquals(listOf(Suspicion.UnknownTransaction), detect(before(), now(nonce = 9, ownSent = 4)))
    }

    @Test
    fun anUnknownTransactionIsReportedEvenIfThePersonUsedTheApp() {
        // Using the app explains this app's own payments, which are counted anyway: nothing explains this one.
        assertEquals(listOf(Suspicion.UnknownTransaction), detect(before(), now(nonce = 8), appUsed = true))
    }

    @Test
    fun aPaymentCountedButNotYetMinedIsNotReported() {
        // The app counted a payment the node accepted, which the previous look didn't see yet.
        assertTrue(detect(before(), now(nonce = 7, ownSent = 4)).isEmpty())
    }

    @Test
    fun withoutAKnownCountNothingIsComparedAndNothingIsHidden() {
        assertTrue(detect(before(nonce = null), now(nonce = 99)).isEmpty())
    }

    @Test
    fun aLowerCountFromAConfusedNodeIsNotAnAlarm() {
        assertTrue(detect(before(), now(nonce = 5)).isEmpty())
    }

    // --- money that left without a payment ---

    @Test
    fun aBalanceThatFellWithoutAPaymentIsReportedWithTheExactAmount() {
        val found = detect(before(), now(balances(usdc = "60.25")))
        assertEquals(listOf(Suspicion.MoneyLeft(Asset.USDC, checkNotNull(Asset.USDC.parse("39.75")))), found)
    }

    @Test
    fun everyAssetThatFellIsReported() {
        val found = detect(before(balances("100", "50", "10")), now(balances("90", "40", "9")))
        assertEquals(listOf(Asset.USDC, Asset.EURC, Asset.USYC), found.map { (it as Suspicion.MoneyLeft).asset })
    }

    @Test
    fun aDropBelowOneCentIsIgnored() {
        assertTrue(detect(before(), now(balances(usdc = "99.995"))).isEmpty())
        assertEquals(1, detect(before(), now(balances(usdc = "99.99"))).size)
    }

    @Test
    fun aBalanceThatGrewIsNotAlarming() {
        assertTrue(detect(before(), now(balances(usdc = "500", eurc = "80"))).isEmpty())
    }

    @Test
    fun aDropWhileTheAppWasUsedIsTheirOwn() {
        assertTrue(detect(before(), now(balances(usdc = "10")), appUsed = true).isEmpty())
    }

    @Test
    fun aDropWithAnUnknownTransactionIsReportedOnlyAsThatTransaction() {
        // The transaction explains the drop; two alarms for one event would be noise.
        assertEquals(listOf(Suspicion.UnknownTransaction), detect(before(), now(balances(usdc = "10"), nonce = 8)))
    }

    @Test
    fun aDropWhileTheWalletSentPaymentsItselfIsNotReported() {
        assertTrue(detect(before(), now(balances(usdc = "10"), nonce = 8, ownSent = 4)).isEmpty())
    }

    @Test
    fun withoutOldBalancesNothingFalls() {
        assertTrue(detect(before(balances = null), now(balances("0"))).isEmpty())
    }

    @Test
    fun theUsdcDropIsMeasuredInItsOwnEighteenDecimals() {
        val found = detect(before(), now(balances(usdc = "99.5"))).single() as Suspicion.MoneyLeft
        assertEquals(Asset.USDC.decimals, found.amount.decimals)
        assertEquals("0.5", found.amount.toBigDecimal().stripTrailingZeros().toPlainString())
    }

    // --- new permissions ---

    private val someLimit = PermissionKey(usdcToken, shop, unlimited = false)
    private val all = PermissionKey(usdcToken, thief, unlimited = true)

    @Test
    fun aNewPermissionIsReported() {
        val found = detect(before(), now(permissions = setOf(someLimit)))
        assertEquals(listOf(Suspicion.NewPermission(usdcToken, shop, unlimited = false)), found)
    }

    @Test
    fun aKnownPermissionIsNotNews() {
        assertTrue(detect(before(permissions = setOf(someLimit)), now(permissions = setOf(someLimit))).isEmpty())
    }

    @Test
    fun aPermissionThatWasRemovedIsNotNews() {
        assertTrue(detect(before(permissions = setOf(someLimit, all)), now(permissions = setOf(all))).isEmpty())
    }

    @Test
    fun aPermissionGrowingToUnlimitedIsNews() {
        val found = detect(
            before(permissions = setOf(PermissionKey(usdcToken, thief, unlimited = false))),
            now(permissions = setOf(all)),
        )
        assertEquals(listOf(Suspicion.NewPermission(usdcToken, thief, unlimited = true)), found)
    }

    @Test
    fun unlimitedPermissionsComeFirst() {
        val found = detect(before(), now(permissions = setOf(someLimit, PermissionKey(eurcToken, thief, true), all)))
        assertEquals(listOf(true, true, false), found.map { (it as Suspicion.NewPermission).unlimited })
    }

    @Test
    fun aPermissionGivenWhileThePersonUsedTheAppIsTheirOwn() {
        // A swap approves Permit2 from inside the app.
        assertTrue(detect(before(), now(permissions = setOf(someLimit)), appUsed = true).isEmpty())
    }

    @Test
    fun withoutAPermissionScanNothingIsSaid() {
        // Mainnet's explorer is closed, or it was busy this time: not knowing is not an alarm.
        assertTrue(detect(before(permissions = setOf(someLimit)), now(permissions = null)).isEmpty())
        assertTrue(detect(before(permissions = null), now(permissions = setOf(all))).isEmpty())
    }

    // --- everything at once ---

    @Test
    fun theWorstComesFirst() {
        val found = detect(before(), now(nonce = 8, permissions = setOf(all)))
        assertEquals(listOf(Suspicion.UnknownTransaction, Suspicion.NewPermission(usdcToken, thief, true)), found)
    }
}
