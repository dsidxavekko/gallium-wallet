package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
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

/** One row of the asset list: "EURC  Euro  €250.00". */
data class AssetLine(val asset: Asset, val text: String)

/**
 * [balanceText] is the dollar (USDC) balance, null until it first arrives; on errors the last known values stay.
 * [assets] lists every asset the wallet holds, USDC first, and is empty when it holds only dollars.
 * [refreshing] is true only while a pull-to-refresh the user started is running.
 */
data class HomeUiState(
    val networkName: String,
    val balanceText: String? = null,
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
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, rpc: ChainRpc, balances: AssetBalances, history: ActivityRepository, contactBook: ContactBook) :
        this(seedVault, rpc, balances, history, contactBook, Dispatchers.IO)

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

    /**
     * Reloads the balance. Automatic refreshes (each time the screen shows) are silent;
     * [manual] (pull-to-refresh) shows the indicator until the balance is in.
     */
    fun refresh(manual: Boolean = false) {
        if (manual) _state.update { it.copy(refreshing = true) }
        history?.let { repository -> viewModelScope.launch { repository.refresh(force = manual) } }
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            val all = try {
                withContext(io) { seedVault.address() }?.let { balances.of(it) }
            } catch (_: ChainException) {
                null
            }
            _state.update {
                if (all != null) {
                    // Native USDC (18 decimals) is the full dollar balance, including what goes to fees.
                    val usdc = all.getValue(Asset.USDC)
                    val held = all.filter { (asset, amount) -> asset == Asset.USDC || !amount.isZero }
                    val lines = if (held.size > 1) held.map { (asset, amount) -> AssetLine(asset, AssetFormat.balance(asset, amount)) } else emptyList()
                    it.copy(balanceText = DollarFormat.balance(usdc), assets = lines, refreshing = false, error = false)
                } else {
                    it.copy(refreshing = false, error = true)
                }
            }
        }
    }

    private companion object {
        const val RECENT = 3
    }
}
