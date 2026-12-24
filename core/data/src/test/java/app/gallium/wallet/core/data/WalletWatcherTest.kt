package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WalletWatcherTest {

    private fun balances(usdc: String = "0", eurc: String = "0", usyc: String = "0") = mapOf(
        Asset.USDC to checkNotNull(Asset.USDC.parse(usdc)),
        Asset.EURC to checkNotNull(Asset.EURC.parse(eurc)),
        Asset.USYC to checkNotNull(Asset.USYC.parse(usyc)),
    )

    /** Keeps each wallet's memory apart, like the real stores. */
    private class MemoryBalances : IncomingStore {
        val snapshots = mutableMapOf<WalletProfile, IncomingSnapshot>()
        val snapshot get() = snapshots[WalletProfile.REAL] ?: IncomingSnapshot(null)
        private fun get(profile: WalletProfile) = snapshots[profile] ?: IncomingSnapshot(null)
        override suspend fun read(profile: WalletProfile) = get(profile)
        override suspend fun saveLook(profile: WalletProfile, balances: Map<Asset, TokenAmount>, uses: Long) {
            snapshots[profile] = get(profile).copy(balances = balances, usesAtLook = uses)
        }
        override suspend fun saveAnnounced(profile: WalletProfile, balances: Map<Asset, TokenAmount>, ownSent: Long) {
            snapshots[profile] = get(profile).copy(announced = balances, announcedOwnSent = ownSent)
        }
        override suspend fun markUsed(profile: WalletProfile) {
            snapshots[profile] = get(profile).copy(uses = get(profile).uses + 1)
        }
        override suspend fun clear(profile: WalletProfile) {
            snapshots.remove(profile)
        }
    }

    private class MemoryWatch(private val open: () -> WalletProfile) : WatchStore {
        val memories = mutableMapOf<WalletProfile, WatchMemory>()
        val counts = mutableMapOf<WalletProfile, Long>()
        val memory get() = memories[WalletProfile.REAL] ?: WatchMemory(null, 0, null)
        override suspend fun read(profile: WalletProfile) = memories[profile] ?: WatchMemory(null, 0, null)
        override suspend fun ownSent(profile: WalletProfile) = counts[profile] ?: 0L
        override suspend fun recordSent() {
            counts[open()] = (counts[open()] ?: 0L) + 1
        }
        override suspend fun save(profile: WalletProfile, nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?) {
            memories[profile] = WatchMemory(nonce, ownSent, permissions)
        }
        override suspend fun clear(profile: WalletProfile) {
            memories.remove(profile)
            counts.remove(profile)
        }
    }

    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val token = EvmAddress("0x3600000000000000000000000000000000000000")
    private val spender = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private var openWallet = WalletProfile.REAL
    private var onChain = balances()
    private var chainNonce = 4L
    private var permissions: Set<PermissionKey>? = emptySet()
    private var offline = false
    private var scanFails = false
    private val store = MemoryBalances()
    private val watch = MemoryWatch { openWallet }
    private var onRead: () -> Unit = {}

    private fun watcher(address: EvmAddress? = owner, scan: Boolean = true) = WalletWatcher(
        vault = Vault(address),
        readBalances = {
            if (offline) throw ChainException("offline")
            onRead()
            onChain
        },
        readNonce = {
            if (offline) throw ChainException("offline")
            BigInteger.valueOf(chainNonce)
        },
        readPermissions = if (scan) {
            {
                if (scanFails) throw ChainException("explorer busy")
                permissions!!
            }
        } else {
            null
        },
        balanceStore = store,
        watchStore = watch,
        openWallet = { openWallet },
    )

    // --- money received (the rules are in IncomingMoneyTest) ---

    @Test
    fun theFirstCheckOnlyRemembersTheBalances() = runTest {
        onChain = balances(usdc = "50")
        assertTrue(watcher().check().isEmpty)
        assertEquals(onChain, store.snapshot.balances)
        assertEquals(BigInteger.valueOf(4), watch.memory.nonce)
    }

    @Test
    fun laterChecksReportWhatArrivedOnce() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        onChain = balances(usdc = "75")
        assertEquals(Asset.USDC, watcher.check().received.single().asset)
        assertTrue("it was already announced", watcher.check().isEmpty)
    }

    private suspend fun WalletWatcher.seen(shown: Map<Asset, TokenAmount>) = markSeen(checkNotNull(startSeen()), shown)

    private fun usdc(amount: String) = checkNotNull(Asset.USDC.parse(amount))

    @Test
    fun moneyArrivingWhileTheAppIsUsedButNotShownIsStillAnnounced() = runTest {
        // Old rule: any use of the app silenced the look. Without a payment from the app, growth can only come from outside.
        val watcher = watcher()
        onChain = balances(eurc = "10")
        watcher.check()
        watcher.markAppUsed() // e.g. a reminder opened Send directly; Home never refreshed
        onChain = balances(eurc = "20")
        assertEquals(Received(Asset.EURC, checkNotNull(Asset.EURC.parse("10"))), watcher.check().received.single())
    }

    @Test
    fun moneyAfterThePersonLeftIsAnnouncedEvenWithoutALookInBetween() = runTest {
        // Closing the app from Recents kills it before the look it asks for can be queued.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        watcher.markAppUsed()
        watcher.seen(balances(usdc = "50")) // Home showed $50
        watcher.markAppUsed() // ...and the person left
        onChain = balances(usdc = "62")
        val received = watcher.check().received.single()
        assertEquals(Asset.USDC, received.asset)
        assertEquals(usdc("12"), received.amount)
        assertTrue(received.exact)
    }

    @Test
    fun whatHomeAlreadyShowedIsNotAnnounced() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        onChain = balances(usdc = "62")
        watcher.markAppUsed()
        watcher.seen(onChain) // the person saw $62 in the app
        assertTrue(watcher.check().isEmpty)
    }

    @Test
    fun theAppsOwnSwapIsNotAnnouncedNowOrLater() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "50", eurc = "0")
        watcher.check()
        watcher.markAppUsed()
        watcher.seen(onChain)
        watch.recordSent() // a swap: dollars out, euros in, and the person left from the swap screen
        onChain = balances(usdc = "40", eurc = "9")
        assertTrue(watcher.check().received.isEmpty())
        assertTrue("the swap is not news on a later look either", watcher.check().received.isEmpty())
        onChain = balances(usdc = "40", eurc = "14")
        assertEquals(Received(Asset.EURC, checkNotNull(Asset.EURC.parse("5"))), watcher.check().received.single())
    }

    @Test
    fun moneyBeforeAPaymentFromTheAppIsStillAnnounced() = runTest {
        // BL-1: Home showed $50, a friend paid $20, the person paid $10 and left from the Done screen.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        watcher.markAppUsed()
        watcher.seen(onChain)
        watch.recordSent()
        onChain = balances(usdc = "60")
        val first = watcher.check().received.single()
        assertEquals(Asset.USDC, first.asset)
        assertFalse("the own payment hides part of it, so no figure is promised", first.exact)
        // ...and money after that is measured from what was just announced, exactly.
        onChain = balances(usdc = "65")
        assertEquals(Received(Asset.USDC, usdc("5")), watcher.check().received.single())
    }

    @Test
    fun aQuietLookDoesNotMoveTheBaselinePastUntoldMoney() = runTest {
        // BL-1 verify: look 1 at $50, an app payment, look 2 at $80, look 3 at $85.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        watcher.markAppUsed()
        watch.recordSent()
        onChain = balances(usdc = "80")
        assertEquals(usdc("30"), watcher.check().received.single().amount)
        onChain = balances(usdc = "85")
        assertEquals(Received(Asset.USDC, usdc("5")), watcher.check().received.single())
    }

    @Test
    fun aPaymentAlreadyShownOnHomeDoesNotSilenceLaterMoney() = runTest {
        // BL-2: Home showed $50, the person paid $10, Home showed $40, then $100 arrived.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        watcher.seen(onChain)
        watch.recordSent()
        onChain = balances(usdc = "40")
        watcher.seen(onChain)
        onChain = balances(usdc = "140")
        assertEquals(Received(Asset.USDC, usdc("100")), watcher.check().received.single())
    }

    @Test
    fun anUndeliveredAnnouncementIsMadeAgainLater() = runTest {
        // SD-18: notifications were off when the money came; once they are back, the money is still news.
        val watcher = watcher()
        onChain = balances(usdc = "10")
        watcher.check()
        onChain = balances(usdc = "30")
        assertEquals(1, watcher.check { Delivery.NONE }.received.size)
        assertEquals(1, watcher.check { Delivery.NONE }.received.size)
        assertEquals(Received(Asset.USDC, usdc("20")), watcher.check().received.single())
        assertTrue(watcher.check().isEmpty)
    }

    @Test
    fun anUndeliveredWarningIsMadeAgainLater() = runTest {
        val watcher = watcher()
        watcher.check()
        chainNonce = 5
        assertEquals(1, watcher.check { Delivery.NONE }.suspicious.size)
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun homeBalancesReadBeforeANewerLookAreNotUsed() = runTest {
        // BL-4: Home started reading ($50), a look read $62 and announced it, then Home's older picture arrived.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        val mark = checkNotNull(watcher.startSeen())
        onChain = balances(usdc = "62")
        assertEquals(1, watcher.check().received.size)
        watcher.markSeen(mark, balances(usdc = "50"))
        assertTrue("not announced twice", watcher.check().isEmpty)
    }

    @Test
    fun balancesStillLoadingWhenThePersonLeftAreNotTakenAsSeen() = runTest {
        // BL-3: the read finished after the person had left the app.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        val mark = checkNotNull(watcher.startSeen())
        watcher.noteLeft()
        watcher.markSeen(mark, balances(usdc = "70"))
        onChain = balances(usdc = "70")
        assertEquals(Received(Asset.USDC, usdc("20")), watcher.check().received.single())
    }

    @Test
    fun aClockSetBackDoesNotSilenceAlerts() = runTest {
        // BL-5: nothing compares wall-clock times any more; uses and looks are counted.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        watcher.markAppUsed()
        watcher.seen(onChain)
        watcher.markAppUsed()
        onChain = balances(usdc = "51")
        assertEquals(1, watcher.check().received.size)
    }

    @Test
    fun theDecoyWalletIsNeverWatchedOrWrittenTo() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        openWallet = WalletProfile.DECOY
        onChain = balances(usdc = "70")
        assertTrue(watcher.check().isEmpty)
        assertNull(watcher.startSeen())
        watcher.markAppUsed()
        assertEquals(setOf(WalletProfile.REAL), store.snapshots.keys)
        openWallet = WalletProfile.REAL
        assertEquals(1, watcher.check().received.size)
    }

    @Test
    fun aLookThatStraddlesADecoyUnlockKeepsTheRealWalletsMemory() = runTest {
        // SD-2: the decoy opens while the chain is read. Nothing lands in the decoy's store, and the real wallet's
        // money is not shown now but is not lost either.
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        onChain = balances(usdc = "70")
        onRead = { openWallet = WalletProfile.DECOY }
        val report = watcher.check { if (openWallet == WalletProfile.DECOY) Delivery.NONE else Delivery.ALL }
        assertEquals(1, report.received.size)
        assertEquals(setOf(WalletProfile.REAL), store.snapshots.keys)
        assertTrue(watch.memories.keys.all { it == WalletProfile.REAL })
        onRead = {}
        openWallet = WalletProfile.REAL
        assertEquals(Received(Asset.USDC, usdc("20")), watcher.check().received.single())
    }

    @Test
    fun theDecoyWalletsPaymentsDoNotCountForTheRealOne() = runTest {
        val watcher = watcher()
        watcher.check()
        openWallet = WalletProfile.DECOY
        watch.recordSent()
        openWallet = WalletProfile.REAL
        chainNonce = 5
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
    }

    @Test
    fun twoLooksAtOnceAnnounceTheMoneyOnce() = runTest {
        // SD-9: the periodic look and the one after leaving the app ran together.
        val watcher = watcher()
        onChain = balances(usdc = "10")
        watcher.check()
        onChain = balances(usdc = "30")
        val both = listOf(async { watcher.check() }, async { watcher.check() }).awaitAll()
        assertEquals(1, both.sumOf { it.received.size })
    }

    @Test
    fun forgetStartsOverQuietly() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "10")
        watcher.check()
        watcher.forget()
        onChain = balances(usdc = "30")
        assertTrue(watcher.check().isEmpty)
    }

    @Test
    fun aFailedReadKeepsTheOldMemorySoNothingIsLost() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "5")
        watcher.check()
        offline = true
        try {
            watcher.check()
            fail("expected ChainException")
        } catch (_: ChainException) {
        }
        offline = false
        onChain = balances(usdc = "9")
        assertEquals(1, watcher.check().received.size)
    }

    @Test
    fun withoutAWalletThereIsNothingToWatch() = runTest {
        assertTrue(watcher(address = null).check().isEmpty)
        assertNull(store.snapshot.balances)
        assertNull(watch.memory.nonce)
    }

    // --- suspicious activity ---

    @Test
    fun aTransactionFromElsewhereIsReportedOnce() = runTest {
        val watcher = watcher()
        watcher.check()
        chainNonce = 5
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
        assertTrue("already reported", watcher.check().suspicious.isEmpty())
    }

    @Test
    fun theAppsOwnPaymentIsNotReported() = runTest {
        val watcher = watcher()
        watcher.check()
        watch.recordSent() // the app sent a payment, and the chain count grew by one
        chainNonce = 5
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun anUnknownTransactionIsReportedEvenWhenThePersonUsedTheApp() = runTest {
        val watcher = watcher()
        watcher.check()
        watcher.markAppUsed()
        chainNonce = 5
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
    }

    @Test
    fun moneyThatLeftWithoutAPaymentIsReported() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "100")
        watcher.check()
        onChain = balances(usdc = "40")
        assertEquals(Asset.USDC, (watcher.check().suspicious.single() as Suspicion.MoneyLeft).asset)
    }

    @Test
    fun aNewPermissionIsReportedOnceAndOnlyAfterTheFirstLook() = runTest {
        val watcher = watcher()
        permissions = setOf(PermissionKey(token, spender, unlimited = true))
        assertTrue("the first look only remembers", watcher.check().suspicious.isEmpty())
        val other = PermissionKey(token, owner, unlimited = false)
        permissions = permissions!! + other
        assertEquals(listOf(Suspicion.NewPermission(token, owner, unlimited = false)), watcher.check().suspicious)
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun aBusyExplorerSkipsPermissionsAndKeepsWhatWasKnown() = runTest {
        val watcher = watcher()
        watcher.check()
        scanFails = true
        permissions = setOf(PermissionKey(token, spender, unlimited = true))
        assertTrue(watcher.check().suspicious.isEmpty())
        assertEquals(emptySet<PermissionKey>(), watch.memory.permissions)
        // When the explorer is back, the permission given meanwhile is news.
        scanFails = false
        assertEquals(1, watcher.check().suspicious.size)
    }

    @Test
    fun withoutAnExplorerPermissionsAreNotWatchedButTheRestIs() = runTest {
        val watcher = watcher(scan = false)
        watcher.check()
        assertNull(watch.memory.permissions)
        chainNonce = 5
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
    }

    @Test
    fun withTheSuspiciousSwitchOffNothingIsReportedAndPermissionsAreForgotten() = runTest {
        val watcher = watcher()
        permissions = setOf(PermissionKey(token, spender, unlimited = true))
        watcher.check()
        assertEquals(1, watch.memory.permissions!!.size)
        chainNonce = 5
        assertTrue(watcher.check(suspicious = false).suspicious.isEmpty())
        assertNull("so turning it on again starts from scratch", watch.memory.permissions)
        // The nonce kept up, so the transaction made while it was off is not reported later either.
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun withTheMoneySwitchOffArrivalsAreNotReportedButStillRemembered() = runTest {
        val watcher = watcher()
        watcher.check()
        onChain = balances(usdc = "30")
        assertTrue(watcher.check(incoming = false).received.isEmpty())
        assertEquals(onChain, store.snapshot.balances)
        // Turning it on later does not announce that old money.
        assertTrue(watcher.check().received.isEmpty())
    }

    @Test
    fun theCountOfOwnPaymentsIsReadBeforeTheChain() = runTest {
        // A payment accepted while a look is under way is counted at the next look, never reported as foreign.
        val watcher = WalletWatcher(
            vault = Vault(owner),
            readBalances = {
                watch.recordSent() // the app sends right after the count was read...
                onChain
            },
            readNonce = { BigInteger.valueOf(chainNonce).also { chainNonce++ } }, // ...and the chain already shows it
            readPermissions = null,
            balanceStore = store,
            watchStore = watch,
            openWallet = { openWallet },
        )
        watcher.check()
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun aPaymentStillBeingSentIsNotCalledForeign() = runTest {
        val watcher = watcher()
        watcher.check()
        chainNonce = 5 // the node already counts it...
        launch {
            delay(2_000)
            watch.recordSent() // ...and the app only once the receipt is in
        }
        assertTrue(watcher.check().suspicious.isEmpty())
        assertTrue(watcher.check().suspicious.isEmpty())
    }

    @Test
    fun aForeignTransactionIsNotExplainedByAPaymentSentWhileWaiting() = runTest {
        val watcher = watcher()
        watcher.check()
        chainNonce = 5 // someone else's
        launch {
            delay(2_000)
            chainNonce = 6
            watch.recordSent()
        }
        assertEquals(listOf(Suspicion.UnknownTransaction), watcher.check().suspicious)
    }

    private class Vault(private val address: EvmAddress?) : SeedVault {
        override fun hasWallet() = address != null
        override fun address() = address
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
        override fun pinLockoutRemaining(): Long = error("unused")
        override fun isBiometricsEnabled(): Boolean = error("unused")
        override fun biometricCipherForEnroll(): Cipher = error("unused")
        override fun disableBiometrics() = Unit
        override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
        override fun biometricCipherForUnlock(): Cipher? = error("unused")
        override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
    }
}
