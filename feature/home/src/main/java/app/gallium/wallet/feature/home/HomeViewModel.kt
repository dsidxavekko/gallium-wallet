package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.PortfolioValue
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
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

/** What the big number is: everything that could be priced, or only the dollars (no euro rate yet). */
enum class BalanceLabel { TOTAL, DOLLARS }

/**
 * [balanceText] is the big number, null until balances first arrive; on errors the last known values stay.
 * It is the total in dollars ("≈ $1,563.80" once euros are converted), or only the dollars while no euro rate
 * is known ([balanceLabel]). [leftOut] are held assets the total can't include (USYC has no price on Arc).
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
)

@HiltViewModel
class HomeViewModel internal constructor(
    private val seedVault: SeedVault,
    rpc: ChainRpc,
    private val balances: AssetBalances,
    private val history: ActivityRepository?,
    contactBook: ContactBook?,
    private val rates: ExchangeRates?,
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(
        seedVault: SeedVault,
        rpc: ChainRpc,
        balances: AssetBalances,
        history: ActivityRepository,
        contactBook: ContactBook,
        rates: ExchangeRates,
    ) : this(seedVault, rpc, balances, history, contactBook, rates, Dispatchers.IO)

    private val _state = MutableStateFlow(HomeUiState(networkName = rpc.network.name))
    val state: StateFlow<HomeUiState> = combine(
        _state,
        history?.state ?: flowOf(ActivityState()),
        contactBook?.contacts ?: flowOf(emptyList()),
    ) { home, activity, contacts ->
        home.copy(
            recent = activity.items?.take(RECENT),
            names = activity.names + contacts.associate { it.address to it.name },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)
    private var loading: Job? = null

    /** The last euro rate seen, so later refreshes don't flicker back to "Dollars" while it reloads. */
    private var eurUsd: BigDecimal? = null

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
                _state.update { homeBalance(it, all, eurUsd).copy(refreshing = false, error = false) }
                // Ask for the euro rate only when there are euros: no third-party request for everyone else.
                val euros = all[Asset.EURC]?.isZero == false
                if (euros && rates != null) {
                    val rate = rates.eurUsd() ?: return@launch
                    eurUsd = rate
                    _state.update { homeBalance(it, all, rate) }
                }
            } finally {
                // Also covers a pull that started while this refresh was already running.
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    private companion object {
        const val RECENT = 3
    }
}

/** The balance card and asset rows for [all] balances, given the euro rate if known. */
internal fun homeBalance(state: HomeUiState, all: Map<Asset, TokenAmount>, eurUsd: BigDecimal?): HomeUiState {
    val held = all.filter { (asset, amount) -> asset == Asset.USDC || !amount.isZero }
    val lines = if (held.size > 1) {
        held.map { (asset, amount) ->
            val usd = if (asset == Asset.USDC) null else PortfolioValue.usd(asset, amount, eurUsd)
            AssetLine(asset, AssetFormat.balance(asset, amount), usd?.let(DollarFormat::approx))
        }
    } else {
        emptyList()
    }
    val euros = held.containsKey(Asset.EURC) && held.getValue(Asset.EURC).isZero.not()
    if (euros && eurUsd == null) {
        // No rate yet: show what is certain — the dollars — and say so.
        return state.copy(
            balanceText = DollarFormat.balance(all.getValue(Asset.USDC)),
            balanceLabel = BalanceLabel.DOLLARS,
            leftOut = emptySet(),
            assets = lines,
        )
    }
    val total = PortfolioValue.total(all, eurUsd)
    return state.copy(
        balanceText = if (total.converted) DollarFormat.approx(total.usd) else DollarFormat.balance(total.usd),
        balanceLabel = BalanceLabel.TOTAL,
        leftOut = total.left,
        assets = lines,
    )
}
