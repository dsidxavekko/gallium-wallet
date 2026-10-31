package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FiatFormat
import app.gallium.wallet.core.chain.PortfolioValue
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.ExchangeRates
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the asset list: "EURC  Euro  €250.00", with "≈ $279.30" when it was converted. */
data class AssetLine(val asset: Asset, val text: String, val usdText: String? = null)

/**
 * What the big number is: the total of everything that could be priced, or — while a needed euro rate isn't
 * known yet — only the part that is certain, in its own money ("Dollars" or "Euros").
 */
enum class BalanceLabel { TOTAL, DOLLARS, EUROS }

/**
 * [balanceText] is the big number, null until balances first arrive; on errors the last known values stay.
 * It is the total in the currency chosen in Settings ("$1,563.80" / "€1,399.74"),
 * or only the certain part while no euro rate is known ([balanceLabel]). [leftOut] are held assets the total
 * can't include (USYC has no price on Arc).
 * [assets] lists every asset the wallet holds, USDC first, and is empty when it holds only dollars.
 * [refreshing] is true only while a pull-to-refresh the user started is running.
 */
data class HomeUiState(
    val networkName: String,
    val balanceText: String? = null,
    val balanceLabel: BalanceLabel = BalanceLabel.TOTAL,
    val leftOut: Set<Asset> = emptySet(),
    val assets: List<AssetLine> = emptyList(),
    val refreshing: Boolean = false,
    val error: Boolean = false,
    /** The latest few activities (null until history first loads); [names] are contacts over explorer names. */
    val recent: List<Activity>? = null,
    val names: Map<EvmAddress, String> = emptyMap(),
    /** Offer the first-transfer tutorial: test networks only, until it's finished or dismissed. */
    val showTutorial: Boolean = false,
)

@HiltViewModel
class HomeViewModel internal constructor(
    private val seedVault: SeedVault,
    rpc: ChainRpc,
    private val balances: AssetBalances,
    private val history: ActivityRepository?,
    contactBook: ContactBook?,
    private val rates: ExchangeRates?,
    private val settings: AppSettings?,
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(
        seedVault: SeedVault,
        rpc: ChainRpc,
        balances: AssetBalances,
        history: ActivityRepository,
        contactBook: ContactBook,
        rates: ExchangeRates,
        settings: AppSettings,
    ) : this(seedVault, rpc, balances, history, contactBook, rates, settings, Dispatchers.IO)

    private val _state = MutableStateFlow(HomeUiState(networkName = rpc.network.name))
    val state: StateFlow<HomeUiState> = combine(
        _state,
        history?.state ?: flowOf(ActivityState()),
        contactBook?.contacts ?: flowOf(emptyList()),
        settings?.tutorialDone ?: flowOf(true),
    ) { home, activity, contacts, tutorialDone ->
        home.copy(
            recent = activity.items?.take(RECENT),
            names = activity.names + contacts.associate { it.address to it.name },
            showTutorial = rpc.network.faucetUrl != null && !tutorialDone,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)
    private var loading: Job? = null

    /** The latest balances, kept so a currency switch redraws the total without a network round trip. */
    private var current: Map<Asset, TokenAmount>? = null
    private var currency = Fiat.USD

    /** The last euro rate seen, so later refreshes don't flicker back to the partial figure while it reloads. */
    private var eurUsd: BigDecimal? = null

    init {
        settings?.let { prefs ->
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
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            try {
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
                loadRate(all)
            } finally {
                // Also covers a pull that started while this refresh was already running.
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /** "Not now" on the tutorial card: it stays available in Settings. */
    fun dismissTutorial() {
        settings?.let { prefs -> viewModelScope.launch { prefs.setTutorialDone(true) } }
    }

    private fun show(all: Map<Asset, TokenAmount>) = _state.update { homeBalance(it, all, eurUsd, currency) }

    /** Asks for the euro rate only when the total needs one: no third-party request for everyone else. */
    private suspend fun loadRate(all: Map<Asset, TokenAmount>) {
        if (rates == null || !PortfolioValue.needsRate(all, currency)) return
        val rate = rates.eurUsd() ?: return
        eurUsd = rate
        // The latest balances: a refresh may have finished while the rate was loading.
        show(current ?: all)
    }

    private companion object {
        const val RECENT = 3
    }
}

/** The balance card and asset rows for [all] balances in [currency], given the euro rate if known. */
internal fun homeBalance(state: HomeUiState, all: Map<Asset, TokenAmount>, eurUsd: BigDecimal?, currency: Fiat = Fiat.USD): HomeUiState {
    val held = all.filter { (asset, amount) -> asset == Asset.USDC || !amount.isZero }
    val lines = if (held.size > 1) {
        held.map { (asset, amount) ->
            // Each other-currency row also shows its value in the chosen currency ("≈ $279.30").
            val converted = if (asset == currency.native) null else PortfolioValue.value(asset, amount, eurUsd, currency)
            AssetLine(asset, AssetFormat.balance(asset, amount), converted?.let { FiatFormat.approx(currency, it) })
        }
    } else {
        emptyList()
    }
    if (eurUsd == null && PortfolioValue.needsRate(all, currency)) {
        // No rate yet: show what is certain, in its own money, and say so. The chosen currency's own token
        // if there is any, otherwise the dollars.
        val ownHeld = all[currency.native]?.isZero == false
        val shown = if (ownHeld) currency else Fiat.USD
        return state.copy(
            balanceText = AssetFormat.balance(shown.native, all[shown.native] ?: shown.native.zero()),
            balanceLabel = if (shown == Fiat.USD) BalanceLabel.DOLLARS else BalanceLabel.EUROS,
            leftOut = emptySet(),
            assets = lines,
        )
    }
    val total = PortfolioValue.total(all, eurUsd, currency)
    return state.copy(
        // No "≈" on the big number, even when a rate went into it: the asset rows show what was converted.
        balanceText = FiatFormat.balance(currency, total.value),
        balanceLabel = BalanceLabel.TOTAL,
        leftOut = total.left,
        assets = lines,
    )
}
