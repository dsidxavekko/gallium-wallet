package app.gallium.wallet.feature.home

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ExchangeRates
import app.gallium.wallet.core.data.WalletProfile
import app.gallium.wallet.core.data.SeenBalances
import app.gallium.wallet.core.data.SeenMark
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.BackupReminder
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTokenBalance
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.NoticeApi
import app.gallium.wallet.core.chain.PublisherMessage
import app.gallium.wallet.core.chain.ServerNotice
import app.gallium.wallet.core.crypto.SignedTransactionFields
import app.gallium.wallet.core.data.TokenChoices
import app.gallium.wallet.core.data.TokenVisibility
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.math.BigDecimal
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SeedVault
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(
        rpc: ChainRpc,
        vaultAddress: EvmAddress? = address,
        rates: ExchangeRates? = null,
        settings: AppSettings? = null,
        explorer: ExplorerApi? = null,
        visibility: TokenVisibility? = null,
        appLock: AppLock? = null,
        profile: ActiveProfile? = null,
        noteRecipients: NoteRecipients? = null,
        noticeApi: NoticeApi? = null,
        appVersion: String? = "0.9.1",
        seen: SeenBalances? = null,
    ) = HomeViewModel(
        Vault(vaultAddress), rpc, AssetBalances(rpc), null, rates, settings, dispatcher, explorer, visibility, appLock, profile, { clock },
        noteRecipients, noticeApi, appVersion, seen,
    )

    private var clock = 1_000_000_000_000L

    @Test
    fun lockNowLocksTheWalletAtOnce() = runTest(dispatcher) {
        val lock = AppLock(Vault(address))
        lock.unlock()
        val vm = viewModel(Rpc { usdc("1") }, appLock = lock)
        assertFalse(lock.locked.value)
        vm.lockNow()
        assertTrue(lock.locked.value)
    }

    private val moon = EvmAddress("0x6b64b4BE058d33Fc37f45a92Ff7A45DA41DbF12b")
    private val fake = EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2")
    private val held = listOf(
        ExplorerTokenBalance(moon, "Moon Token", "MOON", 18, BigInteger.TEN.pow(19)),
        ExplorerTokenBalance(fake, "USD Coin", "USDC", 6, BigInteger.valueOf(5_000_000)),
        // Circle's own EURC from the explorer is ignored: it's read from the chain as an asset.
        ExplorerTokenBalance(ArcNetwork.TESTNET.eurc, "EURC", "EURC", 6, BigInteger.ONE),
    )

    @Test
    fun otherTokensAreListedAndJunkIsHidden() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("3") }, explorer = Explorer(held))
        vm.refresh()
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(listOf(OtherTokenLine(moon, "Moon Token", "MOON", "10.00 MOON")), state.otherTokens)
        assertEquals(listOf(fake), state.hiddenTokens.map { it.token })
        // Other tokens open the list even with only dollars of Circle's money.
        assertEquals(listOf(AssetLine(Asset.USDC, "$3.00")), state.assets)
    }

    @Test
    fun simpleModeHidesOtherTokensAndTheSwapButtonButNotCirclesMoney() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = viewModel(
            Rpc(tokens = mapOf(ArcNetwork.TESTNET.eurc to BigInteger("250000000"))) { usdc("3") },
            explorer = Explorer(held),
            settings = settings,
        )
        vm.refresh()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.otherTokens.size)
        settings.setSimpleMode(true)
        advanceUntilIdle()
        val simple = vm.state.value
        assertTrue(simple.simple)
        assertTrue(simple.otherTokens.isEmpty())
        assertTrue(simple.hiddenTokens.isEmpty())
        assertFalse(simple.swapAvailable)
        // The euros the wallet holds are still listed.
        assertTrue(simple.assets.any { it.asset == Asset.EURC })
        settings.setSimpleMode(false)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.otherTokens.size)
    }

    @Test
    fun simpleModeShowsOneNumberWhenItIsTheWholeTruth() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        settings.simple.value = true
        val euros = mapOf(ArcNetwork.TESTNET.eurc to BigInteger("250000000"))
        // With a euro rate the total covers everything: no token list, just the number.
        val priced = viewModel(Rpc(tokens = euros) { usdc("3") }, rates = { BigDecimal("1.10") }, settings = settings)
        priced.refresh()
        advanceUntilIdle()
        assertEquals(BalanceLabel.TOTAL, priced.state.value.balanceLabel)
        assertTrue(priced.state.value.assets.isEmpty())
        // Without one the number is only part of the money, so the list stays to show the rest.
        val unpriced = viewModel(Rpc(tokens = euros) { usdc("3") }, rates = { null }, settings = settings)
        unpriced.refresh()
        advanceUntilIdle()
        assertTrue(unpriced.state.value.assets.any { it.asset == Asset.EURC })
    }

    @Test
    fun simpleModeExplainsReceiveThenSendOnceEach() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = viewModel(Rpc { usdc("3") }, settings = settings)
        advanceUntilIdle()
        // Full mode never shows hints.
        assertNull(vm.state.value.hint)
        settings.setSimpleMode(true)
        advanceUntilIdle()
        assertEquals(HomeAction.RECEIVE, vm.state.value.hint)
        vm.actionUsed(HomeAction.RECEIVE)
        advanceUntilIdle()
        assertEquals(HomeAction.SEND, vm.state.value.hint)
        vm.dismissHint()
        advanceUntilIdle()
        assertNull(vm.state.value.hint)
        // Turning the mode off and on again doesn't repeat what was already explained.
        settings.setSimpleMode(false)
        settings.setSimpleMode(true)
        advanceUntilIdle()
        assertNull(vm.state.value.hint)
    }

    @Test
    fun userChoicesMoveTokensBetweenLists() = runTest(dispatcher) {
        val visibility = Visibility()
        val vm = viewModel(Rpc { usdc("3") }, explorer = Explorer(held), visibility = visibility)
        vm.refresh()
        advanceUntilIdle()
        visibility.setHidden(moon, true)
        visibility.setHidden(fake, false)
        advanceUntilIdle()
        assertEquals(listOf(fake), vm.state.value.otherTokens.map { it.token })
        assertEquals(listOf(moon), vm.state.value.hiddenTokens.map { it.token })
    }

    @Test
    fun busyExplorerKeepsTheAssetsAndTheLastList() = runTest(dispatcher) {
        val explorer = Explorer(held)
        val vm = viewModel(Rpc { usdc("3") }, explorer = explorer)
        vm.refresh()
        advanceUntilIdle()
        explorer.down = true
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$3.00", vm.state.value.balanceText)
        assertEquals(1, vm.state.value.otherTokens.size)
    }

    @Test
    fun automaticRefreshIsSilent() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("12.5") })
        vm.refresh()
        runCurrent()
        assertFalse(vm.state.value.refreshing)
        advanceUntilIdle()
        assertEquals("$12.50", vm.state.value.balanceText)
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun pullToRefreshShowsTheIndicatorUntilTheBalanceIsIn() = runTest(dispatcher) {
        val reply = CompletableDeferred<TokenAmount>()
        val vm = viewModel(Rpc { reply.await() })
        vm.refresh(manual = true)
        runCurrent()
        assertTrue(vm.state.value.refreshing)
        reply.complete(usdc("3"))
        advanceUntilIdle()
        assertFalse(vm.state.value.refreshing)
        assertEquals("$3.00", vm.state.value.balanceText)
    }

    @Test
    fun pullDuringAnAutomaticRefreshShowsTheIndicatorUntilItEnds() = runTest(dispatcher) {
        val reply = CompletableDeferred<TokenAmount>()
        val vm = viewModel(Rpc { reply.await() })
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.refreshing)

        vm.refresh(manual = true)
        runCurrent()
        assertTrue(vm.state.value.refreshing)
        reply.complete(usdc("7"))
        advanceUntilIdle()
        assertFalse(vm.state.value.refreshing)
        assertEquals("$7.00", vm.state.value.balanceText)
    }

    @Test
    fun networkErrorKeepsTheLastBalanceAndStopsTheIndicator() = runTest(dispatcher) {
        var fail = false
        val vm = viewModel(Rpc { if (fail) throw ChainException("offline") else usdc("5") })
        vm.refresh()
        advanceUntilIdle()
        fail = true
        vm.refresh(manual = true)
        advanceUntilIdle()
        assertEquals("$5.00", vm.state.value.balanceText)
        assertTrue(vm.state.value.error)
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun missingAddressDoesNotLeaveTheIndicatorSpinning() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("1") }, vaultAddress = null)
        vm.refresh(manual = true)
        advanceUntilIdle()
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun onlyDollarsMeansNoAssetList() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("3") })
        vm.refresh()
        advanceUntilIdle()
        assertEquals(emptyList<AssetLine>(), vm.state.value.assets)
    }

    @Test
    fun withoutAEuroRateTheBigNumberIsOnlyDollars() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        val vm = viewModel(Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { usdc("3") }, rates = { null })
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(AssetLine(Asset.USDC, "$3.00"), AssetLine(Asset.EURC, "€250.00")), vm.state.value.assets)
        assertEquals("$3.00", vm.state.value.balanceText)
        assertEquals(BalanceLabel.DOLLARS, vm.state.value.balanceLabel)
    }

    @Test
    fun eurosAreAddedToTheTotalAtTheRate() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        val vm = viewModel(Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { usdc("1284.5") }, rates = { BigDecimal("1.1172") })
        vm.refresh()
        advanceUntilIdle()
        // 250 × 1.1172 = 279.30; 1,284.50 + 279.30 = 1,563.80.
        assertEquals("$1,563.80", vm.state.value.balanceText)
        assertEquals(BalanceLabel.TOTAL, vm.state.value.balanceLabel)
        assertEquals(
            listOf(AssetLine(Asset.USDC, "$1,284.50"), AssetLine(Asset.EURC, "€250.00", "≈ $279.30")),
            vm.state.value.assets,
        )
    }

    @Test
    fun usycIsListedButLeftOutOfTheTotal() = runTest(dispatcher) {
        val usyc = ArcNetwork.TESTNET.usyc
        val vm = viewModel(Rpc(tokens = mapOf(usyc to BigInteger("12500000"))) { usdc("10") }, rates = { error("no euros, no rate request") })
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$10.00", vm.state.value.balanceText)
        assertEquals(setOf(Asset.USYC), vm.state.value.leftOut)
        assertEquals(AssetLine(Asset.USYC, "12.50 USYC"), vm.state.value.assets.last())
    }

    @Test
    fun noEurosMeansNoRateRequest() = runTest(dispatcher) {
        var asked = false
        val vm = viewModel(Rpc { usdc("3") }, rates = { asked = true; BigDecimal.ONE })
        vm.refresh()
        advanceUntilIdle()
        assertEquals(false, asked)
        assertEquals("$3.00", vm.state.value.balanceText)
    }

    @Test
    fun theTotalStaysInDollarsAndEurosShowBelowIt() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        val vm = viewModel(
            Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { usdc("1284.5") },
            rates = { BigDecimal("1.1172") },
            settings = Settings(Fiat.EUR),
        )
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$1,563.80", vm.state.value.balanceText)
        assertEquals(BalanceLabel.TOTAL, vm.state.value.balanceLabel)
        assertEquals("≈ €1,399.74", vm.state.value.secondaryText)
        assertEquals(
            listOf(AssetLine(Asset.USDC, "$1,284.50"), AssetLine(Asset.EURC, "€250.00", "≈ $279.30")),
            vm.state.value.assets,
        )
    }

    @Test
    fun switchingTheCurrencyRedrawsWithoutReloadingBalances() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        var balanceReads = 0
        val settings = Settings(Fiat.USD)
        val vm = viewModel(
            Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { balanceReads++; usdc("1284.5") },
            rates = { BigDecimal("1.1172") },
            settings = settings,
        )
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$1,563.80", vm.state.value.balanceText)
        assertEquals(null, vm.state.value.secondaryText)
        settings.setTotalCurrency(Fiat.EUR)
        advanceUntilIdle()
        assertEquals("$1,563.80", vm.state.value.balanceText)
        assertEquals("≈ €1,399.74", vm.state.value.secondaryText)
        assertEquals(1, balanceReads)
    }

    private fun rates(eurUsd: BigDecimal?, perUsd: Map<Fiat, BigDecimal>) = object : ExchangeRates {
        override suspend fun eurUsd() = eurUsd
        override suspend fun perUsd(currency: Fiat) = perUsd[currency]
    }

    @Test
    fun anotherCurrencyIsShownSmallerBelowTheDollars() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        val vm = viewModel(
            Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { usdc("1284.5") },
            rates = rates(BigDecimal("1.1172"), mapOf(Fiat.CZK to BigDecimal("22.346"))),
            settings = Settings(Fiat.CZK),
        )
        vm.refresh()
        advanceUntilIdle()
        // (1,284.50 + 250 × 1.1172) × 22.346 = 34,944.67…
        assertEquals("$1,563.80", vm.state.value.balanceText)
        assertEquals(BalanceLabel.TOTAL, vm.state.value.balanceLabel)
        assertEquals("≈ 34,944.67 Kč", vm.state.value.secondaryText)
    }

    @Test
    fun onlyDollarsInAnotherCurrencyNeedNoEuroRate() = runTest(dispatcher) {
        val vm = viewModel(
            Rpc { usdc("100") },
            rates = object : ExchangeRates {
                override suspend fun eurUsd(): BigDecimal? = error("dollars alone need no euro rate")
                override suspend fun perUsd(currency: Fiat) = BigDecimal("22.30")
            },
            settings = Settings(Fiat.CZK),
        )
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$100.00", vm.state.value.balanceText)
        assertEquals("≈ 2,230.00 Kč", vm.state.value.secondaryText)
    }

    @Test
    fun anotherCurrencyWithoutItsRateLeavesOnlyTheDollars() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("3") }, rates = rates(BigDecimal("1.1172"), emptyMap()), settings = Settings(Fiat.PLN))
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$3.00", vm.state.value.balanceText)
        assertEquals(BalanceLabel.TOTAL, vm.state.value.balanceLabel)
        assertEquals(null, vm.state.value.secondaryText)
    }

    @Test
    fun switchingBetweenCurrenciesNeverReusesAnotherCurrencysRate() = runTest(dispatcher) {
        val settings = Settings(Fiat.CZK)
        val vm = viewModel(
            Rpc { usdc("100") },
            rates = rates(BigDecimal("1.1172"), mapOf(Fiat.CZK to BigDecimal("22.30"))),
            settings = settings,
        )
        vm.refresh()
        advanceUntilIdle()
        assertEquals("≈ 2,230.00 Kč", vm.state.value.secondaryText)
        // Zloty has no rate: the line goes away instead of showing the crown rate under a zloty sign.
        settings.setTotalCurrency(Fiat.PLN)
        advanceUntilIdle()
        assertEquals(null, vm.state.value.secondaryText)
        assertEquals("$100.00", vm.state.value.balanceText)
    }

    @Test
    fun theBackupClockStartsWithTheFirstRunAndNoCardShowsYet() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = viewModel(Rpc { usdc("3") }, settings = settings)
        advanceUntilIdle()
        assertEquals(clock, settings.backup.value.startedAt)
        assertEquals(false, vm.state.value.showBackupCheck)
    }

    @Test
    fun theBackupCardShowsAfterTwoWeeksAndLaterHidesItForAWeek() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = viewModel(Rpc { usdc("3") }, settings = settings)
        advanceUntilIdle()
        // Two weeks pass: the saved start date is now that old (the screen re-reads it when settings change).
        settings.backup.value = BackupCheckState(startedAt = clock - BackupReminder.FIRST_AFTER_DAYS * BackupReminder.DAY_MS)
        advanceUntilIdle()
        assertEquals(true, vm.state.value.showBackupCheck)

        vm.snoozeBackupCheck()
        advanceUntilIdle()
        assertEquals(false, vm.state.value.showBackupCheck)
    }

    @Test
    fun theDecoyWalletNeverShowsTheBackupCardOrTheDriveOffer() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val profile = ActiveProfile()
        val vm = viewModel(Rpc { usdc("3") }, settings = settings, profile = profile)
        advanceUntilIdle()
        settings.backup.value = BackupCheckState(startedAt = clock - BackupReminder.FIRST_AFTER_DAYS * BackupReminder.DAY_MS)
        advanceUntilIdle()
        assertEquals(true, vm.state.value.showBackupCheck)

        profile.set(WalletProfile.DECOY)
        settings.backup.value = settings.backup.value.copy(startedAt = clock - 2 * BackupReminder.FIRST_AFTER_DAYS * BackupReminder.DAY_MS)
        advanceUntilIdle()
        assertEquals(false, vm.state.value.showBackupCheck)
        assertEquals(false, vm.state.value.offerCloudBackup)
    }

    @Test
    fun theBackupCardOffersDriveUntilACopyWasSaved() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = viewModel(Rpc { usdc("3") }, settings = settings)
        advanceUntilIdle()
        val old = clock - BackupReminder.FIRST_AFTER_DAYS * BackupReminder.DAY_MS
        settings.backup.value = BackupCheckState(startedAt = old)
        advanceUntilIdle()
        assertEquals(true, vm.state.value.offerCloudBackup)

        settings.backup.value = BackupCheckState(startedAt = old, cloudBackedUpAt = clock - 1)
        advanceUntilIdle()
        assertEquals(false, vm.state.value.offerCloudBackup)
        assertEquals(true, vm.state.value.showBackupCheck)
    }

    /** Records what Home reports as shown; the mark says which refresh it belongs to. */
    private class Seen(private val fails: Boolean = false) : SeenBalances {
        val shown = mutableListOf<Map<Asset, TokenAmount>>()
        var started = 0
        override suspend fun start(): SeenMark {
            started++
            return SeenMark(0, 0, 0)
        }
        override suspend fun shown(mark: SeenMark, balances: Map<Asset, TokenAmount>) {
            if (fails) throw IllegalStateException("the decoy's store is gone")
            shown += balances
        }
    }

    @Test
    fun homeTellsTheBackgroundCheckWhatWasShownOnlyWhileMoneyAlertsAreOn() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val profile = ActiveProfile()
        val seen = Seen()
        val vm = viewModel(Rpc { usdc("3") }, settings = settings, profile = profile, seen = seen)
        vm.refresh()
        advanceUntilIdle()
        assertTrue("alerts are off", seen.shown.isEmpty())

        settings.alerts.value = true
        vm.refresh()
        advanceUntilIdle()
        // Every asset, the empty ones too: a missing one would count as zero and make its whole balance look new.
        assertEquals(Asset.entries.toSet(), seen.shown.single().keys)
        assertEquals(usdc("3"), seen.shown.single()[Asset.USDC])
        assertTrue(Asset.entries.filter { it != Asset.USDC }.all { seen.shown.single().getValue(it).units.signum() == 0 })

        profile.set(WalletProfile.DECOY)
        vm.refresh()
        advanceUntilIdle()
        assertEquals("the decoy wallet has no alerts", 1, seen.shown.size)
    }

    @Test
    fun balancesUnderTheLockScreenAreNotTakenAsSeen() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD).apply { alerts.value = true }
        val lock = AppLock(Vault(address)) // locked from the start
        val seen = Seen()
        val vm = viewModel(Rpc { usdc("3") }, settings = settings, appLock = lock, seen = seen)
        vm.refresh()
        advanceUntilIdle()
        assertTrue(seen.shown.isEmpty())
        lock.unlock()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(1, seen.shown.size)
    }

    @Test
    fun aFailedSeenNoteDoesNotCrashHome() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD).apply { alerts.value = true }
        val vm = viewModel(Rpc { usdc("3") }, settings = settings, seen = Seen(fails = true))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(false, vm.state.value.error)
    }

    @Test
    fun aFailedOtherTokenLoadIsTriedAgainOnTheNextAutomaticRefresh() = runTest(dispatcher) {
        val explorer = Explorer(emptyList()).apply { down = true }
        var asked = 0
        val counting = object : ExplorerApi by explorer {
            override suspend fun tokenBalances(owner: EvmAddress) = also { asked++ }.let { explorer.tokenBalances(owner) }
        }
        val vm = viewModel(Rpc { usdc("3") }, explorer = counting)
        vm.refresh()
        advanceUntilIdle()
        explorer.down = false
        clock += 1_000 // well inside the one-minute pause
        vm.refresh()
        advanceUntilIdle()
        assertEquals(2, asked)
        clock += 1_000
        vm.refresh()
        advanceUntilIdle()
        assertEquals("a successful load does pause it", 2, asked)
    }

    @Test
    fun theDecoyWalletDoesNotStartTheBackupClock() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val profile = ActiveProfile().apply { set(WalletProfile.DECOY) }
        viewModel(Rpc { usdc("3") }, settings = settings, profile = profile)
        advanceUntilIdle()
        assertEquals(null, settings.backup.value.startedAt)
    }

    @Test
    fun noWalletMeansNoBackupClock() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        viewModel(Rpc { usdc("3") }, vaultAddress = null, settings = settings)
        advanceUntilIdle()
        assertEquals(null, settings.backup.value.startedAt)
    }

    @Test
    fun withoutAEuroRateOnlyTheDollarsAreShownAndNoSecondLine() = runTest(dispatcher) {
        val eurc = ArcNetwork.TESTNET.eurc
        val vm = viewModel(Rpc(tokens = mapOf(eurc to BigInteger("250000000"))) { usdc("3") }, rates = { null }, settings = Settings(Fiat.EUR))
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$3.00", vm.state.value.balanceText)
        assertEquals(BalanceLabel.DOLLARS, vm.state.value.balanceLabel)
        assertEquals(null, vm.state.value.secondaryText)
    }

    @Test
    fun noSecondLineWhenNoOtherCurrencyIsChosen() = runTest(dispatcher) {
        val vm = viewModel(Rpc { usdc("3") }, rates = { error("no rate needed") }, settings = Settings(Fiat.USD))
        vm.refresh()
        advanceUntilIdle()
        assertEquals("$3.00", vm.state.value.balanceText)
        assertEquals(null, vm.state.value.secondaryText)
    }

    /** The Gallium server's notice: [answer] null means the request fails. */
    private class Notice(private val answer: ServerNotice?, override val isAvailable: Boolean = true) : NoticeApi {
        var calls = 0

        override suspend fun notice(chainId: Long?): ServerNotice {
            calls++
            return answer ?: throw ChainException("Server down")
        }
    }

    private fun TestScope.noticeShown(answer: ServerNotice?, appVersion: String? = "0.9.1", available: Boolean = true): HomeUiState {
        val vm = viewModel(Rpc { usdc("1") }, noticeApi = Notice(answer, available), appVersion = appVersion)
        advanceUntilIdle()
        return vm.state.value
    }

    @Test
    fun aNewerReleaseIsOffered() = runTest(dispatcher) {
        assertEquals("0.9.2", noticeShown(ServerNotice("0.9.2", null)).newVersion)
        assertEquals("1.0", noticeShown(ServerNotice("1.0", null), appVersion = "0.9.1-debug").newVersion)
    }

    @Test
    fun theSameOrAnOlderReleaseIsNotOffered() = runTest(dispatcher) {
        assertNull(noticeShown(ServerNotice("0.9.1", null)).newVersion)
        assertNull(noticeShown(ServerNotice("0.9.0", null)).newVersion)
        assertNull(noticeShown(ServerNotice(null, null)).newVersion)
        // The installed version is unknown: nothing to compare with.
        assertNull(noticeShown(ServerNotice("0.9.2", null), appVersion = null).newVersion)
    }

    @Test
    fun noServerMeansNoRequestAndNoCards() = runTest(dispatcher) {
        val api = Notice(ServerNotice("0.9.2", PublisherMessage("Hello", warning = false)), isAvailable = false)
        val vm = viewModel(Rpc { usdc("1") }, noticeApi = api)
        advanceUntilIdle()
        assertEquals(0, api.calls)
        assertNull(vm.state.value.newVersion)
        assertNull(vm.state.value.message)
    }

    @Test
    fun aFailingServerShowsNothing() = runTest(dispatcher) {
        val state = noticeShown(null)
        assertNull(state.newVersion)
        assertNull(state.message)
        assertFalse(state.error)
    }

    @Test
    fun thePublishersMessageIsShownAndCloseHidesIt() = runTest(dispatcher) {
        val warning = PublisherMessage("Mainnet is slow today", warning = true)
        val vm = viewModel(Rpc { usdc("1") }, noticeApi = Notice(ServerNotice("0.9.1", warning)))
        advanceUntilIdle()
        assertEquals(warning, vm.state.value.message)
        vm.dismissMessage()
        advanceUntilIdle()
        assertNull(vm.state.value.message)
    }

    @Test
    fun laterHidesTheNewVersionAndRefreshesDoNotAskAgain() = runTest(dispatcher) {
        val api = Notice(ServerNotice("0.9.2", PublisherMessage("Hello", warning = false)))
        val vm = viewModel(Rpc { usdc("1") }, noticeApi = api)
        advanceUntilIdle()
        vm.dismissUpdate()
        vm.refresh()
        vm.refresh(manual = true)
        advanceUntilIdle()
        assertNull(vm.state.value.newVersion)
        // Closing one card leaves the other.
        assertEquals("Hello", vm.state.value.message?.text)
        assertEquals(1, api.calls)
    }

    private class Explorer(private val balances: List<ExplorerTokenBalance>, private val sent: List<ExplorerTx> = emptyList()) : ExplorerApi {
        var down = false
        var sentDown = false
        override suspend fun sentTransactions(address: EvmAddress) = if (sentDown) throw ChainException("down") else sent
        override suspend fun tokenBalances(owner: EvmAddress) =
            if (down) throw ChainException("Explorer is busy (HTTP 429)", rateLimited = true) else balances
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress) = error("unused")
        override suspend fun transactions(address: EvmAddress) = error("unused")
        override suspend fun tokenTransfers(address: EvmAddress) = error("unused")
        override suspend fun tokenHolders(token: EvmAddress) = error("unused")
        override suspend fun isVerified(contract: EvmAddress) = error("unused")
    }

    private class Visibility : TokenVisibility {
        override val choices = MutableStateFlow(TokenChoices())
        override suspend fun setHidden(token: EvmAddress, hidden: Boolean) {
            choices.value = choices.value.let {
                if (hidden) TokenChoices(it.hidden + token, it.shown - token) else TokenChoices(it.hidden - token, it.shown + token)
            }
        }
    }

    // The payment-notes offer. The signed transaction is ethers.js output for the key 0x11…11 (address 0x19E7…Ff2A).
    private val alice = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val aliceHash = "0x" + "aa".repeat(32)

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val signedByAlice = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = hex("1563915e194d8cfba1943570603f7606a3115508"), value = BigInteger("500000000000000000"),
        data = hex("474e01deadbeef"), hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    private fun aliceSent() = ExplorerTx(aliceHash, alice, alice, TokenAmount.zero(18), ByteArray(0), TokenAmount.zero(18), false, 1_700_000_000, null)

    /** A wallet whose explorer lists [sent] as its own transactions. */
    private fun TestScope.notesVm(
        balance: String = "3",
        sent: List<ExplorerTx> = emptyList(),
        settings: Settings = Settings(Fiat.USD),
        profile: ActiveProfile? = null,
        explorer: Explorer = Explorer(emptyList(), sent),
    ): HomeViewModel {
        val rpc = Rpc(signed = signedByAlice) { usdc(balance) }
        return viewModel(rpc, vaultAddress = alice, settings = settings, explorer = explorer, profile = profile, noteRecipients = NoteRecipients(rpc, explorer, rpc.network))
    }

    @Test
    fun aFundedWalletThatNeverSignedAnythingIsOfferedNotes() = runTest(dispatcher) {
        val vm = notesVm()
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.state.value.offerNotes)
    }

    @Test
    fun aWalletWhoseKeyIsAlreadyReadableIsNeverOfferedNotes() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = notesVm(sent = listOf(aliceSent()), settings = settings)
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)
        // Remembered, so later visits to Home don't ask the explorer again.
        assertTrue(settings.notesDone.value)
    }

    @Test
    fun anEmptyWalletIsNotOfferedNotes() = runTest(dispatcher) {
        val vm = notesVm(balance = "0")
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)
    }

    @Test
    fun theDecoyWalletIsNotOfferedNotes() = runTest(dispatcher) {
        val profile = ActiveProfile().also { it.set(WalletProfile.DECOY) }
        val vm = notesVm(profile = profile)
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)
    }

    @Test
    fun anAnsweredOfferIsNotMadeAgain() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD).also { it.notesDone.value = true }
        val vm = notesVm(settings = settings)
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)
    }

    @Test
    fun notNowHidesTheOfferForGood() = runTest(dispatcher) {
        val settings = Settings(Fiat.USD)
        val vm = notesVm(settings = settings)
        vm.refresh()
        advanceUntilIdle()
        vm.dismissNotes()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)
        assertTrue(settings.notesDone.value)
    }

    @Test
    fun anExplorerThatFailsOffersNothingAndIsAskedAgainNextTime() = runTest(dispatcher) {
        val explorer = Explorer(emptyList()).also { it.sentDown = true }
        val vm = notesVm(explorer = explorer)
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offerNotes)

        explorer.sentDown = false
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.state.value.offerNotes)
    }

    private fun usdc(text: String) = TokenAmount.parse(text, Usdc.NATIVE_DECIMALS)!!

    private class Settings(currency: Fiat) : AppSettings {
        private val chosen = MutableStateFlow(currency)
        override val themeMode: Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM)
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override val accentColor: Flow<AccentColor> = flowOf(AccentColor.WALLPAPER)
        override suspend fun setAccentColor(accent: AccentColor) = Unit
        override val totalCurrency: Flow<Fiat> = chosen
        override suspend fun setTotalCurrency(currency: Fiat) { chosen.value = currency }
        override val tutorialDone: Flow<Boolean> = flowOf(true)
        override suspend fun setTutorialDone(done: Boolean) = Unit
        val alerts = MutableStateFlow(false)
        override val incomingAlerts: Flow<Boolean> = alerts
        override suspend fun setIncomingAlerts(enabled: Boolean) = Unit
        override val suspiciousAlerts: Flow<Boolean> = flowOf(false)
        override suspend fun setSuspiciousAlerts(enabled: Boolean) = Unit
        val used = MutableStateFlow(emptySet<String>())
        override val usedActions: Flow<Set<String>> = used
        override suspend fun markActionUsed(action: String) { used.value = used.value + action }
        val simple = MutableStateFlow(false)
        override val simpleMode: Flow<Boolean> = simple
        override suspend fun setSimpleMode(enabled: Boolean) { simple.value = enabled }
        val notesDone = MutableStateFlow(false)
        override val notesCardDone: Flow<Boolean> = notesDone
        override suspend fun markNotesCardDone() { notesDone.value = true }
        val backup = MutableStateFlow(BackupCheckState())
        override val backupCheck: Flow<BackupCheckState> = backup
        override suspend fun startBackupClock(now: Long) {
            if (backup.value.startedAt == null) backup.value = backup.value.copy(startedAt = now)
        }
        override suspend fun markBackupChecked(now: Long) {
            backup.value = backup.value.copy(checkedAt = now, snoozedUntil = null)
        }
        override suspend fun snoozeBackupReminder(until: Long) {
            backup.value = backup.value.copy(snoozedUntil = until)
        }
    }

    private class Rpc(
        private val tokens: Map<EvmAddress, BigInteger> = emptyMap(),
        private val signed: SignedTransactionFields? = null,
        private val balance: suspend () -> TokenAmount,
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = balance()
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
            Abi.word(tokens[to] ?: BigInteger.ZERO)
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun signedTransaction(hash: String): SignedTransactionFields? = signed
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
