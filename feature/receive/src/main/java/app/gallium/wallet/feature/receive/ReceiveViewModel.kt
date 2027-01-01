package app.gallium.wallet.feature.receive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.PaymentRequest
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.qr.QrMatrix
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.amount.AmountKeys
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the person is typing on the "Request an amount" step. */
data class RequestEntry(val asset: Asset = Asset.USDC, val text: String = "")

/** The amount typed so far, or null while it is empty, zero or not a number. A trailing "." ("5.") counts as "5". */
internal fun RequestEntry.amount(): TokenAmount? = asset.parse(text.removeSuffix("."))?.takeIf { !it.isZero }

/** A finished request: the EIP-681 [uri] behind [qr], and [label] ("$25.00") for headings and the share text. */
class PaymentRequestState(val asset: Asset, val amount: TokenAmount, val uri: String, val qr: QrMatrix) {
    val label: String get() = AssetFormat.amount(asset, amount)
}

/** Null when [entry] has no valid amount yet. */
internal fun buildRequest(network: ArcNetwork, address: EvmAddress, entry: RequestEntry): PaymentRequestState? {
    val amount = entry.amount() ?: return null
    val uri = PaymentRequest.uri(network, address, entry.asset, amount)
    return PaymentRequestState(entry.asset, amount, uri, QrMatrix.encode(uri))
}

data class ReceiveUiState(
    val networkName: String,
    val address: EvmAddress? = null,
    /** The plain address, always available. */
    val qr: QrMatrix? = null,
    /** Set while the amount step is open. */
    val entry: RequestEntry? = null,
    /** Set once an amount has been confirmed: the QR then asks for exactly that. */
    val request: PaymentRequestState? = null,
    /** Simple mode hides "Split a bill". */
    val simple: Boolean = false,
    /** The "hold phones together" step is open. */
    val tap: Boolean = false,
    /** The link for "pay me, any amount", shown to a phone held against this one when no amount was set. */
    val addressLink: String? = null,
    /** The web page that moves USDC here from another network, with this address filled in. */
    val addMoneyLink: String? = null,
) {
    /** What a phone held against this one gets: the requested amount, or just the address. */
    val tapLink: String? get() = request?.uri ?: addressLink
}

@HiltViewModel
class ReceiveViewModel @Inject constructor(
    seedVault: SeedVault,
    private val network: ArcNetwork,
    settings: AppSettings,
    appLock: AppLock,
) : ViewModel() {

    private val _state = MutableStateFlow(ReceiveUiState(network.name))
    val state: StateFlow<ReceiveUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { settings.simpleMode.collect { simple -> _state.update { it.copy(simple = simple) } } }
        // The wallet's own lock ends the tap step too, like leaving the app: no reader gets the link behind the lock.
        viewModelScope.launch { appLock.locked.collect { locked -> if (locked) stopTap() } }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.Default) {
                val address = seedVault.address()
                // Without an amount: the plain address, not an EIP-681 link, since every wallet and exchange scanner reads it.
                ReceiveUiState(
                    network.name,
                    address,
                    address?.let { QrMatrix.encode(it.checksummed) },
                    addressLink = address?.let { PaymentRequest.addressUri(network, it) },
                    addMoneyLink = address?.let { addMoneyUrl(network, it) },
                )
            }
            _state.update { loaded.copy(entry = it.entry, request = it.request, simple = it.simple, tap = it.tap) }
        }
    }

    /** Opens the amount step, starting from the current request if there is one. */
    fun startRequest() = _state.update { state ->
        val current = state.request
        state.copy(entry = current?.let { RequestEntry(it.asset, it.asset.plainText(it.amount)) } ?: RequestEntry())
    }

    fun startTap() = _state.update { if (it.tapLink != null) it.copy(tap = true) else it }

    fun stopTap() = _state.update { it.copy(tap = false) }

    fun cancelEntry() = _state.update { it.copy(entry = null) }

    fun onAsset(asset: Asset) = updateEntry { it.copy(asset = asset) }

    fun onKey(key: Char) = updateEntry { it.copy(text = AmountKeys.type(it.text, key)) }

    fun onBackspace() = updateEntry { it.copy(text = AmountKeys.backspace(it.text)) }

    fun confirmRequest() {
        val state = _state.value
        val address = state.address ?: return
        val entry = state.entry ?: return
        viewModelScope.launch {
            val request = withContext(Dispatchers.Default) { buildRequest(network, address, entry) } ?: return@launch
            _state.update { it.copy(request = request, entry = null) }
        }
    }

    fun clearRequest() = _state.update { it.copy(request = null) }

    private fun updateEntry(change: (RequestEntry) -> RequestEntry) =
        _state.update { state -> state.entry?.let { state.copy(entry = change(it)) } ?: state }
}
