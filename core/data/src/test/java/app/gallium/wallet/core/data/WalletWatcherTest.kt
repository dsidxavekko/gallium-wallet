package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    private class MemoryBalances(var snapshot: IncomingSnapshot = IncomingSnapshot(null, 0, 0)) : IncomingStore {
        override suspend fun read() = snapshot
        override suspend fun saveBalances(balances: Map<Asset, TokenAmount>, now: Long) {
            snapshot = snapshot.copy(balances = balances, checkedAt = now)
        }
        override suspend fun markUsed(now: Long) {
            snapshot = snapshot.copy(usedAt = now)
        }
        override suspend fun clear() {
            snapshot = IncomingSnapshot(null, 0, 0)
        }
    }

    private class MemoryWatch : WatchStore {
        var memory = WatchMemory(null, 0, null)
        var sent = 0L
        override suspend fun read() = memory
        override suspend fun ownSent() = sent
        override suspend fun recordSent() {
            sent++
        }
        override suspend fun save(nonce: BigInteger, ownSent: Long, permissions: Set<PermissionKey>?) {
            memory = WatchMemory(nonce, ownSent, permissions)
        }
        override suspend fun clear() {
            memory = WatchMemory(null, 0, null)
            sent = 0
        }
    }

    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val token = EvmAddress("0x3600000000000000000000000000000000000000")
    private val spender = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private var clock = 1_000L
    private var onChain = balances()
    private var chainNonce = 4L
    private var permissions: Set<PermissionKey>? = emptySet()
    private var offline = false
    private var scanFails = false
    private val store = MemoryBalances()
    private val watch = MemoryWatch()

    private fun watcher(address: EvmAddress? = owner, scan: Boolean = true) = WalletWatcher(
        vault = Vault(address),
        readBalances = {
            if (offline) throw ChainException("offline")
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
        now = { clock },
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
        clock += 900
        onChain = balances(usdc = "75")
        assertEquals(Asset.USDC, watcher.check().received.single().asset)
        clock += 900
        assertTrue("it was already announced", watcher.check().isEmpty)
    }

    @Test
    fun changesMadeWhileUsingTheAppAreNotAnnounced() = runTest {
        val watcher = watcher()
        onChain = balances(eurc = "10")
        watcher.check()
        clock += 100
        watcher.markAppUsed() // the person swapped dollars for euros in the app
        clock += 100
        onChain = balances(eurc = "20")
        assertTrue(watcher.check().isEmpty)
        // ...but the next look after that reports again.
        clock += 900
        onChain = balances(eurc = "27")
        assertEquals(Asset.EURC, watcher.check().received.single().asset)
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
            now = { clock },
        )
        watcher.check()
        assertTrue(watcher.check().suspicious.isEmpty())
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
