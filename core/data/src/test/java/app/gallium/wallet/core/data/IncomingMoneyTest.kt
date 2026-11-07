package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import javax.crypto.Cipher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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

    // --- the watcher ---

    private class MemoryStore(var snapshot: IncomingSnapshot = IncomingSnapshot(null, 0, 0)) : IncomingStore {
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

    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private var clock = 1_000L
    private var onChain = balances()
    private var offline = false
    private val store = MemoryStore()

    private fun watcher(address: EvmAddress? = owner) = IncomingMoneyWatcher(
        vault = Vault(address),
        readBalances = {
            if (offline) throw ChainException("offline")
            onChain
        },
        store = store,
        now = { clock },
    )

    @Test
    fun theFirstCheckOnlyRemembersTheBalances() = runTest {
        onChain = balances(usdc = "50")
        assertTrue(watcher().check().isEmpty())
        assertEquals(onChain, store.snapshot.balances)
    }

    @Test
    fun laterChecksReportWhatArrivedOnce() = runTest {
        val watcher = watcher()
        onChain = balances(usdc = "50")
        watcher.check()
        clock += 900
        onChain = balances(usdc = "75")
        assertEquals(Asset.USDC, watcher.check().single().asset)
        clock += 900
        assertTrue("it was already announced", watcher.check().isEmpty())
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
        assertTrue(watcher.check().isEmpty())
        // ...but the next look after that reports again.
        clock += 900
        onChain = balances(eurc = "27")
        assertEquals(Asset.EURC, watcher.check().single().asset)
    }

    @Test
    fun aFailedReadKeepsTheOldBalancesSoNothingIsLost() = runTest {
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
        assertEquals(1, watcher.check().size)
    }

    @Test
    fun withoutAWalletThereIsNothingToWatch() = runTest {
        assertTrue(watcher(address = null).check().isEmpty())
        assertNull(store.snapshot.balances)
    }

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

    private class Vault(private val address: EvmAddress?) : SeedVault {
        override fun hasWallet() = address != null
        override fun address() = address
        override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
        override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
        override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
        override fun pinLockoutRemaining(): Long = error("unused")
        override fun isBiometricsEnabled(): Boolean = error("unused")
        override fun biometricCipherForEnroll(): Cipher = error("unused")
        override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
        override fun biometricCipherForUnlock(): Cipher? = error("unused")
        override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
        override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
    }
}
