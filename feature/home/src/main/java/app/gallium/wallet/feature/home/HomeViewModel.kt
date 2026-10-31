package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [balanceText] is null until the first balance arrives; on errors the last known balance stays.
 * [refreshing] is true only while a pull-to-refresh the user started is running.
 */
data class HomeUiState(
    val networkName: String,
    val balanceText: String? = null,
    val refreshing: Boolean = false,
    val error: Boolean = false,
)

@HiltViewModel
class HomeViewModel internal constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, rpc: ChainRpc) : this(seedVault, rpc, Dispatchers.IO)

    private val _state = MutableStateFlow(HomeUiState(networkName = rpc.network.name))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var loading: Job? = null

    /**
     * Reloads the balance. Automatic refreshes (each time the screen shows) are silent;
     * [manual] (pull-to-refresh) shows the indicator until the balance is in.
     */
    fun refresh(manual: Boolean = false) {
        if (manual) _state.update { it.copy(refreshing = true) }
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            val text = try {
                withContext(io) { seedVault.address() }
                    // Native balance (18 decimals) is the full USDC balance, including what goes to fees.
                    ?.let { DollarFormat.balance(rpc.nativeBalance(it)) }
            } catch (_: ChainException) {
                null
            }
            _state.update {
                if (text != null) {
                    it.copy(balanceText = text, refreshing = false, error = false)
                } else {
                    it.copy(refreshing = false, error = true)
                }
            }
        }
    }
}
