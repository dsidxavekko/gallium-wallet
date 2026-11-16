package app.gallium.wallet.feature.tutorial

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.ThemeMode
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TutorialViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val rpc = Rpc()
    private val settings = Settings()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val vms = mutableListOf<TutorialViewModel>()

    /** Stops the balance watch at the end: otherwise runTest waits forever for the polling loop to go idle. */
    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        body()
        vms.forEach { it.onPause() }
    }

    private fun TestScope.started(): TutorialViewModel {
        val vm = TutorialViewModel(Vault(address), rpc, settings, dispatcher).also(vms::add)
        vm.onResume()
        vm.onStart()
        runCurrent()
        return vm
    }

    /** One more balance check. */
    private fun TestScope.poll() {
        advanceTimeBy(TutorialViewModel.POLL_MILLIS)
        runCurrent()
    }

    @Test
    fun startsWithTheIntroAndOffersTheFaucet() = test {
        val vm = TutorialViewModel(Vault(address), rpc, settings, dispatcher)
        assertEquals(TutorialStep.Intro, vm.step.value)
        assertEquals("https://faucet.circle.com", vm.faucetUrl)
    }

    @Test
    fun moneyArrivingMovesOnWithTheAmountThatCameIn() = test {
        rpc.balance = usdc("0.5")
        val vm = started()
        val receive = vm.step.value as TutorialStep.Receive
        assertEquals(address, receive.address)
        assertEquals(usdc("0.5"), receive.balance)
        assertFalse(receive.canSkip)

        rpc.balance = usdc("10.5")
        poll()
        assertEquals(TutorialStep.Received(usdc("10"), usdc("10.5")), vm.step.value)
    }

    @Test
    fun theSameBalanceKeepsWaiting() = test {
        rpc.balance = usdc("3")
        val vm = started()
        poll()
        poll()
        assertTrue(vm.step.value is TutorialStep.Receive)
    }

    @Test
    fun enoughAlreadyLetsTheFaucetBeSkipped() = test {
        rpc.balance = usdc("5")
        val vm = started()
        assertTrue((vm.step.value as TutorialStep.Receive).canSkip)
        vm.onSkipReceive()
        runCurrent()
        val send = vm.step.value as TutorialStep.Send
        assertTrue(send.enough)
        assertTrue(send.ready)
    }

    @Test
    fun skippingNeedsEnoughForOneDollarAndTheFee() = test {
        rpc.balance = usdc("1")
        val vm = started()
        vm.onSkipReceive()
        assertTrue(vm.step.value is TutorialStep.Receive)
    }

    @Test
    fun offlineIsShownAndTheLastBalanceKept() = test {
        rpc.balance = usdc("2")
        val vm = started()
        rpc.offline = true
        poll()
        val receive = vm.step.value as TutorialStep.Receive
        assertTrue(receive.offline)
        assertEquals(usdc("2"), receive.balance)
        rpc.offline = false
        rpc.balance = usdc("12")
        poll()
        assertEquals(TutorialStep.Received(usdc("10"), usdc("12")), vm.step.value)
    }

    @Test
    fun noChecksWhileTheScreenIsHidden() = test {
        rpc.balance = usdc("0")
        val vm = started()
        vm.onPause()
        val calls = rpc.balanceCalls
        poll()
        poll()
        assertEquals(calls, rpc.balanceCalls)
        rpc.balance = usdc("10")
        vm.onResume()
        runCurrent()
        assertTrue(vm.step.value is TutorialStep.Received)
    }

    @Test
    fun aTransactionAfterSendingFinishesTheTutorial() = test {
        rpc.balance = usdc("0")
        val vm = started()
        rpc.balance = usdc("10")
        poll()
        vm.onContinue()
        runCurrent()
        assertTrue((vm.step.value as TutorialStep.Send).ready)

        // Off to Send and back without sending: still here.
        vm.onPause()
        vm.onResume()
        runCurrent()
        assertTrue(vm.step.value is TutorialStep.Send)
        assertFalse(settings.done.value)

        vm.onPause()
        rpc.nonce = rpc.nonce + BigInteger.ONE
        vm.onResume()
        runCurrent()
        assertEquals(TutorialStep.Finished, vm.step.value)
        assertTrue(settings.done.value)
    }

    @Test
    fun tooLittleForOneDollarAsksForMore() = test {
        rpc.balance = usdc("0")
        val vm = started()
        rpc.balance = usdc("0.5")
        poll()
        vm.onContinue()
        runCurrent()
        assertFalse((vm.step.value as TutorialStep.Send).enough)
        vm.onMoreDollars()
        runCurrent()
        assertTrue(vm.step.value is TutorialStep.Receive)
    }

    @Test
    fun sendWaitsForTheTransactionCountWhenOffline() = test {
        rpc.balance = usdc("5")
        val vm = started()
        rpc.offline = true
        vm.onSkipReceive()
        runCurrent()
        val send = vm.step.value as TutorialStep.Send
        assertFalse(send.ready)
        assertTrue(send.offline)
        rpc.offline = false
        poll()
        assertTrue((vm.step.value as TutorialStep.Send).ready)
    }

    private fun usdc(text: String) = TokenAmount.parse(text, Usdc.NATIVE_DECIMALS)!!

    private class Rpc : ChainRpc {
        var balance: TokenAmount = TokenAmount.zero(Usdc.NATIVE_DECIMALS)
        var nonce: BigInteger = BigInteger.valueOf(4)
        var offline = false
        var balanceCalls = 0
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount {
            balanceCalls++
            if (offline) throw ChainException("offline")
            return balance
        }
        override suspend fun nonce(address: EvmAddress): BigInteger {
            if (offline) throw ChainException("offline")
            return nonce
        }
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
    }

    private class Settings : AppSettings {
        val done = MutableStateFlow(false)
        override val themeMode: Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM)
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override val accentColor: Flow<AccentColor> = flowOf(AccentColor.WALLPAPER)
        override suspend fun setAccentColor(accent: AccentColor) = Unit
        override val totalCurrency: Flow<Fiat> = flowOf(Fiat.USD)
        override suspend fun setTotalCurrency(currency: Fiat) = Unit
        override val tutorialDone: Flow<Boolean> = done
        override suspend fun setTutorialDone(done: Boolean) { this.done.value = done }
        override val incomingAlerts: Flow<Boolean> = flowOf(false)
        override suspend fun setIncomingAlerts(enabled: Boolean) = Unit
        override val suspiciousAlerts: Flow<Boolean> = flowOf(false)
        override suspend fun setSuspiciousAlerts(enabled: Boolean) = Unit
        override val usedActions: Flow<Set<String>> = flowOf(emptySet())
        override suspend fun markActionUsed(action: String) = Unit
        override val simpleMode: Flow<Boolean> = flowOf(false)
        override suspend fun setSimpleMode(enabled: Boolean) = Unit
        override val backupCheck: Flow<BackupCheckState> = flowOf(BackupCheckState())
        override suspend fun startBackupClock(now: Long) = Unit
        override suspend fun markBackupChecked(now: Long) = Unit
        override suspend fun snoozeBackupReminder(until: Long) = Unit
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
