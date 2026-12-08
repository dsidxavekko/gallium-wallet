package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.AppVersion
import app.gallium.wallet.core.chain.NoteKey
import app.gallium.wallet.core.chain.NoticeApi
import app.gallium.wallet.core.chain.PublisherMessage
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FiatFormat
import app.gallium.wallet.core.chain.PortfolioValue
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.swap.SwapContracts
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.OtherToken
import app.gallium.wallet.core.chain.OtherTokens
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.BackupReminder
import app.gallium.wallet.core.data.ExchangeRates
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.TokenChoices
import app.gallium.wallet.core.data.TokenVisibility
import app.gallium.wallet.core.data.SeenBalances
import app.gallium.wallet.core.data.SeenMark
import app.gallium.wallet.core.data.WalletWatcher
import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the asset list: "EURC  Euro  €250.00", with "≈ $279.30" when it was converted. */
data class AssetLine(val asset: Asset, val text: String, val usdText: String? = null)

/** A held token that isn't Circle's: "Moon Token  MOON  12.5 MOON". [balance] is null when it has no decimals. */
data class OtherTokenLine(val token: EvmAddress, val title: String, val symbol: String?, val balance: String?)

/**
 * What the big number is: the total of everything that could be priced in dollars, or — while a needed euro rate
 * isn't known yet — only the dollars, which are certain.
 */
enum class BalanceLabel { TOTAL, DOLLARS }

/** The two actions Simple mode explains the first time: [key] is what [AppSettings.usedActions] remembers. */
enum class HomeAction(val key: String) { RECEIVE("receive"), SEND("send") }

/**
 * [balanceText] is the big number, null until balances first arrive; on errors the last known values stay.
 * It is always the total in dollars ("$1,563.80"), or only the dollars while no euro rate is known
 * ([balanceLabel]). [secondaryText] is the same total in the currency chosen in Settings, shown smaller below
 * ("≈ CZK 34,944.67"); null when none is chosen or its rate isn't known yet. [leftOut] are held assets the
 * total can't include (USYC has no price on Arc).
 * [assets] lists every asset the wallet holds, USDC first, and is empty when it holds only dollars.
 * [refreshing] is true only while a pull-to-refresh the user started is running.
 */
data class HomeUiState(
    val networkName: String,
    /** Show the Swap button (USDC ↔ EURC): the network has the swap contracts. */
    val swapAvailable: Boolean = false,
    val balanceText: String? = null,
    val balanceLabel: BalanceLabel = BalanceLabel.TOTAL,
    val secondaryText: String? = null,
    val leftOut: Set<Asset> = emptySet(),
    val assets: List<AssetLine> = emptyList(),
    /** The dollars row alone, for when the list shows only because of other tokens. */
    val dollarsLine: AssetLine? = null,
    val refreshing: Boolean = false,
    val error: Boolean = false,
    /** Other tokens the wallet holds, and the ones tucked away as junk (or hidden by hand). */
    val otherTokens: List<OtherTokenLine> = emptyList(),
    val hiddenTokens: List<OtherTokenLine> = emptyList(),
    /** Offer the first-transfer tutorial: test networks only, until it's finished or dismissed. */
    val showTutorial: Boolean = false,
    /** Gently ask the person to prove they still have their recovery phrase (see [BackupReminder]). */
    val showBackupCheck: Boolean = false,
    /** The backup card also offers a locked copy in Google Drive: none was saved yet. */
    val offerCloudBackup: Boolean = false,
    /** Offer to turn on payment notes: the wallet holds money but nobody can write a note to it yet (see `NoteRecipients`). */
    val offerNotes: Boolean = false,
    /** Simple mode: no swap button and no third-party tokens. Money the wallet holds is never hidden (see [AppSettings.simpleMode]). */
    val simple: Boolean = false,
    /** Simple mode: the action to explain right now (Receive first, then Send), null once both were tried. */
    val hint: HomeAction? = null,
    /** A newer release than the one installed, from the Gallium server ("0.9.2"); null when none or dismissed. */
    val newVersion: String? = null,
    /** The publisher's message for everyone, from the Gallium server; null when none or closed. */
    val message: PublisherMessage? = null,
)

@HiltViewModel
class HomeViewModel internal constructor(
    private val seedVault: SeedVault,
    rpc: ChainRpc,
    private val balances: AssetBalances,
    private val history: ActivityRepository?,
    private val rates: ExchangeRates?,
    private val settings: AppSettings?,
    private val io: CoroutineDispatcher,
    private val explorer: ExplorerApi? = null,
    visibility: TokenVisibility? = null,
    private val appLock: AppLock? = null,
    private val profile: ActiveProfile? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val noteRecipients: NoteRecipients? = null,
    private val noticeApi: NoticeApi? = null,
    /** The installed app's version name ("0.9.1"), null when unknown. */
    private val appVersion: String? = null,
    /** Tells the background check what the person saw here, so money arriving later is still announced. */
    private val seen: SeenBalances? = null,
) : ViewModel() {

    @Inject constructor(
        seedVault: SeedVault,
        rpc: ChainRpc,
        balances: AssetBalances,
        history: ActivityRepository,
        rates: ExchangeRates,
        settings: AppSettings,
        explorer: ExplorerApi,
        visibility: TokenVisibility,
        appLock: AppLock,
        profile: ActiveProfile,
        noteRecipients: NoteRecipients,
        noticeApi: NoticeApi,
        watcher: WalletWatcher,
        @ApplicationContext context: Context,
    ) : this(
        seedVault, rpc, balances, history, rates, settings, Dispatchers.IO, explorer, visibility, appLock, profile,
        noteRecipients = noteRecipients,
        noticeApi = noticeApi,
        appVersion = installedVersion(context),
        seen = SeenBalances.of(watcher),
    )

    /** Held tokens that aren't Circle's, null until the explorer first answers. */
    private val others = MutableStateFlow<List<OtherToken>?>(null)

    private val rpcNetwork = rpc.network
    private val _state = MutableStateFlow(HomeUiState(networkName = rpc.network.name, swapAvailable = SwapContracts.ENABLED && rpc.network.swap != null))
    val state: StateFlow<HomeUiState> = combine(
        _state,
        combine(settings?.tutorialDone ?: flowOf(true), settings?.backupCheck ?: flowOf(BackupCheckState()), settings?.simpleMode ?: flowOf(false), ::Triple),
        combine(others, visibility?.choices ?: flowOf(TokenChoices()), settings?.usedActions ?: flowOf(emptySet()), ::Triple),
    ) { home, (tutorialDone, backup, simple), (heldTokens, choices, used) ->
        // Simple mode ignores third-party tokens altogether: nothing to sort, nothing to show.
        val held = if (simple) emptyList() else heldTokens
        val (hidden, shown) = held.orEmpty().partition { OtherTokens.isHidden(it, choices.hidden, choices.shown) }
        home.copy(
            simple = simple,
            hint = if (simple) HomeAction.entries.firstOrNull { it.key !in used } else null,
            swapAvailable = home.swapAvailable && !simple,
            // Simple mode shows one number and no token names, but only while that number is the whole truth:
            // a partial total (no euro rate yet) or a token left out of it (USYC) keeps its list.
            assets = when {
                simple && home.balanceLabel == BalanceLabel.TOTAL && home.leftOut.isEmpty() -> emptyList()
                // Other tokens open the asset list even when Circle's money is just dollars.
                home.assets.isEmpty() && held.orEmpty().isNotEmpty() -> listOfNotNull(home.dollarsLine)
                else -> home.assets
            },
            otherTokens = shown.map(::otherLine),
            hiddenTokens = hidden.map(::otherLine),
            showTutorial = rpc.network.faucetUrl != null && !tutorialDone,
            // The decoy wallet has no recovery phrase worth checking and no cloud copy: no reminders for it.
            showBackupCheck = profile?.isDecoy != true && BackupReminder.isDue(backup, now()),
            offerCloudBackup = profile?.isDecoy != true && backup.offerCloudBackup,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)
    private var loading: Job? = null

    /** The latest balances, kept so a currency switch redraws the total without a network round trip. */
    private var current: Map<Asset, TokenAmount>? = null

    /** The currency chosen in Settings to show below the dollar total; USD means none. */
    private var currency = Fiat.USD

    /** The last euro rate seen, so later refreshes don't flicker back to the partial figure while it reloads. */
    private var eurUsd: BigDecimal? = null

    /** Units per dollar of each currency without a token of its own, kept per currency so a switch never reuses another's rate. */
    private val perUsd = mutableMapOf<Fiat, BigDecimal>()

    init {
        loadNotice()
        settings?.let { prefs ->
            // The backup reminder counts from the first time the app runs with a wallet. Not for the decoy: it never
            // shows the reminder, and the write would create its settings file the first time it is opened, so the
            // app's files would change just because the decoy's PIN was typed.
            if (seedVault.hasWallet() && profile?.isDecoy != true) viewModelScope.launch { prefs.startBackupClock(now()) }
            viewModelScope.launch {
                prefs.totalCurrency.collect { chosen ->
                    currency = chosen
                    current?.let { all ->
                        show(all)
                        loadRate(all)
                    }
                }
            }
        }
    }

    /**
     * Reloads the balance. Automatic refreshes (each time the screen shows) are silent;
     * [manual] (pull-to-refresh) shows the indicator until the balance is in.
     */
    fun refresh(manual: Boolean = false) {
        if (manual) _state.update { it.copy(refreshing = true) }
        history?.let { repository -> viewModelScope.launch { repository.refresh(force = manual) } }
        loadOtherTokens(force = manual)
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            try {
                val mark = seenMark()
                val all = try {
                    withContext(io) { seedVault.address() }?.let { balances.of(it) }
                } catch (_: ChainException) {
                    null
                }
                if (all == null) {
                    _state.update { it.copy(error = true) }
                    return@launch
                }
                current = all
                _state.update { it.copy(refreshing = false, error = false) }
                show(all)
                mark?.let { viewModelScope.launch { rememberSeen(it, all) } }
                loadRate(all)
                checkNotes(all)
            } finally {
                // Also covers a pull that started while this refresh was already running.
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Taken right before the balances are read, so the background check can tell whether they are still news when
     * they reach the screen. Only while money alerts are on, and never for the decoy wallet (it has no alerts).
     */
    private suspend fun seenMark(): SeenMark? {
        val recorder = seen ?: return null
        if (profile?.isDecoy == true || settings?.incomingAlerts?.first() != true) return null
        return try {
            recorder.start()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Not while the lock screen covers Home: nobody has seen the balance then. */
    private suspend fun rememberSeen(mark: SeenMark, all: Map<Asset, TokenAmount>) {
        val recorder = seen ?: return
        if (appLock?.locked?.value == true) return
        try {
            recorder.shown(mark, all)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The note couldn't be written (or the wallet changed meanwhile): the money is then announced later instead.
        }
    }

    /**
     * Asks the Gallium server once per screen for the newest release and the publisher's message. The request is the
     * same for everyone; a failure shows nothing.
     */
    private fun loadNotice() {
        val api = noticeApi?.takeIf { it.isAvailable } ?: return
        viewModelScope.launch {
            val notice = try {
                api.notice(rpcNetwork.chainId)
            } catch (_: ChainException) {
                return@launch
            }
            val newer = notice.latestVersion?.takeIf { latest -> appVersion != null && AppVersion.isNewer(latest, appVersion) }
            _state.update { it.copy(newVersion = newer, message = notice.message) }
        }
    }

    /** "Later" on the new-version card: gone until Home is built again. */
    fun dismissUpdate() = _state.update { it.copy(newVersion = null) }

    /** The close button on the publisher's message: gone until Home is built again. */
    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** The notes offer is worked out once per screen: it costs explorer requests, and the answer rarely changes. */
    private var notesChecked = false

    /**
     * Offers payment notes to a wallet that holds money but has never signed anything, so nobody can write to it.
     * A wallet whose key is already readable is marked as done and never asked again. The real wallet only.
     */
    private suspend fun checkNotes(all: Map<Asset, TokenAmount>) {
        val prefs = settings ?: return
        val finder = noteRecipients ?: return
        if (notesChecked || profile?.isDecoy == true || !rpcNetwork.explorerApiAvailable) return
        if (all.values.none { it.units.signum() > 0 }) return
        if (prefs.notesCardDone.first()) {
            notesChecked = true
            return
        }
        val owner = withContext(io) { seedVault.address() } ?: return
        when (finder.keyOf(owner)) {
            is NoteKey.Ready -> prefs.markNotesCardDone()
            NoteKey.NotYet -> _state.update { it.copy(offerNotes = true) }
            // Couldn't look: ask again at the next refresh.
            NoteKey.Unavailable -> return
        }
        notesChecked = true
    }

    /** "Not now" on the notes card: it stays available in Settings. */
    fun dismissNotes() {
        _state.update { it.copy(offerNotes = false) }
        settings?.let { prefs -> viewModelScope.launch { prefs.markNotesCardDone() } }
    }

    private var loadingOthers: Job? = null

    /** When other tokens were last asked for; 0 = never. */
    private var othersLoadedAt = 0L

    /**
     * Other tokens come from the explorer; if it's busy or down, the last list stays and Circle's assets still show.
     * The explorer allows only about ten requests in a few minutes, so coming back to Home asks again at most every
     * [OTHERS_INTERVAL_MS]; pull-to-refresh ([force]) always asks.
     */
    private fun loadOtherTokens(force: Boolean = false) {
        val api = explorer ?: return
        if (loadingOthers?.isActive == true) return
        if (!force && othersLoadedAt != 0L && now() - othersLoadedAt in 0 until OTHERS_INTERVAL_MS) return
        loadingOthers = viewModelScope.launch {
            val owner = withContext(io) { seedVault.address() } ?: return@launch
            val balances = try {
                api.tokenBalances(owner)
            } catch (_: ChainException) {
                // Not counted as loaded: the next time Home shows, it asks again.
                return@launch
            }
            othersLoadedAt = now()
            others.value = OtherTokens.from(balances, rpcNetwork)
        }
    }

    /** The emergency lock button: show the lock screen right away. */
    fun lockNow() {
        appLock?.lock()
    }

    /** "Not now" on the tutorial card: it stays available in Settings. */
    fun dismissTutorial() {
        settings?.let { prefs -> viewModelScope.launch { prefs.setTutorialDone(true) } }
    }

    /** The person opened [action]: Simple mode has no need to explain it any more. */
    fun actionUsed(action: HomeAction) {
        settings?.let { prefs -> viewModelScope.launch { prefs.markActionUsed(action.key) } }
    }

    /** "Got it" on the hint card. */
    fun dismissHint() {
        state.value.hint?.let(::actionUsed)
    }

    /** "Later" on the backup card: ask again in a week. */
    fun snoozeBackupCheck() {
        settings?.let { prefs -> viewModelScope.launch { prefs.snoozeBackupReminder(BackupReminder.snoozeUntil(now())) } }
    }

    private fun show(all: Map<Asset, TokenAmount>) = _state.update { homeBalance(it, all, eurUsd, currency, perUsd[currency]) }

    /** Asks for rates only when the total needs them: no third-party request for everyone else. */
    private suspend fun loadRate(all: Map<Asset, TokenAmount>) {
        val chosen = currency
        val needsMain = PortfolioValue.needsRate(all, Fiat.USD)
        val needsChosen = chosen != Fiat.USD && PortfolioValue.needsRate(all, chosen)
        if (rates == null || (!needsMain && !needsChosen)) return
        var gotRate = false
        if (needsMain || (needsChosen && chosen.native != null)) {
            rates.eurUsd()?.let {
                eurUsd = it
                gotRate = true
            }
        }
        if (needsChosen && chosen.native == null) {
            rates.perUsd(chosen)?.let {
                perUsd[chosen] = it
                gotRate = true
            }
        }
        if (!gotRate) return
        // The latest balances: a refresh may have finished while the rate was loading.
        show(current ?: all)
    }

    private companion object {
        const val OTHERS_INTERVAL_MS = 60_000L
    }
}

/** The installed app's version name, or null if the system can't tell. */
private fun installedVersion(context: Context): String? =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()

internal fun otherLine(token: OtherToken) = OtherTokenLine(
    token = token.token,
    title = token.name ?: token.symbol ?: token.token.checksummed.let { it.take(6) + "…" + it.takeLast(4) },
    symbol = token.symbol,
    balance = OtherTokens.balanceText(token),
)

/**
 * The balance card and asset rows for [all] balances: the big number is always dollars, and [secondary] (the
 * currency chosen in Settings, USD = none) is shown as a smaller line below it once its rate is known.
 */
internal fun homeBalance(
    state: HomeUiState,
    all: Map<Asset, TokenAmount>,
    eurUsd: BigDecimal?,
    secondary: Fiat = Fiat.USD,
    perUsd: BigDecimal? = null,
): HomeUiState {
    val main = Fiat.USD
    val held = all.filter { (asset, amount) -> asset == Asset.USDC || !amount.isZero }
    fun line(asset: Asset, amount: TokenAmount): AssetLine {
        // Each other-currency row also shows its value in dollars ("≈ $279.30").
        val converted = if (asset == main.native) null else PortfolioValue.value(asset, amount, eurUsd, main)
        return AssetLine(asset, AssetFormat.balance(asset, amount), converted?.let { FiatFormat.approx(main, it) })
    }
    val dollars = line(Asset.USDC, all[Asset.USDC] ?: Asset.USDC.zero())
    val lines = if (held.size > 1) held.map { (asset, amount) -> line(asset, amount) } else emptyList()
    val secondaryText = secondary.takeIf { it != main && PortfolioValue.ratesKnown(all, eurUsd, it, perUsd) }
        ?.let { FiatFormat.approx(it, PortfolioValue.total(all, eurUsd, it, perUsd).value) }
    if (!PortfolioValue.ratesKnown(all, eurUsd, main, null)) {
        // No euro rate yet: show what is certain, the dollars, and say so.
        return state.copy(
            balanceText = AssetFormat.balance(Asset.USDC, all[Asset.USDC] ?: Asset.USDC.zero()),
            balanceLabel = BalanceLabel.DOLLARS,
            secondaryText = null,
            leftOut = emptySet(),
            assets = lines,
            dollarsLine = dollars,
        )
    }
    val total = PortfolioValue.total(all, eurUsd, main)
    return state.copy(
        // No "≈" on the big number, even when a rate went into it: the asset rows show what was converted.
        balanceText = FiatFormat.balance(main, total.value),
        balanceLabel = BalanceLabel.TOTAL,
        secondaryText = secondaryText,
        leftOut = total.left,
        assets = lines,
        dollarsLine = dollars,
    )
}
