package app.gallium.wallet.feature.receive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReceiveUiState(val networkName: String, val address: EvmAddress? = null, val qr: QrMatrix? = null)

@HiltViewModel
class ReceiveViewModel @Inject constructor(seedVault: SeedVault, network: ArcNetwork) : ViewModel() {

    private val _state = MutableStateFlow(ReceiveUiState(network.name))
    val state: StateFlow<ReceiveUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.value = withContext(Dispatchers.Default) {
                val address = seedVault.address()
                // The plain address, not an EIP-681 link: every wallet and exchange scanner reads it.
                ReceiveUiState(network.name, address, address?.let { QrMatrix.encode(it.checksummed) })
            }
        }
    }
}
