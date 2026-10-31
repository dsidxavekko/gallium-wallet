package app.gallium.wallet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [balanceText] is null until the first balance arrives; on errors the last known balance stays. */
data class HomeUiState(
    val networkName: String,
    val balanceText: String? = null,
    val refreshing: Boolean = false,
    val error: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState(networkName = rpc.network.name))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var loading: Job? = null

    fun refresh() {
        if (loading?.isActive == true) return
        _state.update { it.copy(refreshing = true) }
        loading = viewModelScope.launch {
            val text = try {
                val address = withContext(Dispatchers.IO) { seedVault.address() } ?: return@launch
                // Native balance (18 decimals) is the full USDC balance, including what goes to fees.
                DollarFormat.balance(rpc.nativeBalance(address))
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
