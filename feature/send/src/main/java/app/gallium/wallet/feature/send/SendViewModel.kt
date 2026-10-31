package app.gallium.wallet.feature.send

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SendResult
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.TransactionSender
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the address field currently says about its text. */
enum class RecipientCheck {
    /** Nothing typed yet. */
    Empty,

    /** Not an address at all. */
    BadFormat,

    /** Mixed case with a wrong checksum: a typo. Sending is blocked. */
    BadChecksum,

    /** Valid, but all one case, so a typo can't be detected. Allowed, with a "double-check" note. */
    Unverified,

    /** The user's own address. Allowed, with a note. */
    Own,

    Ok,
}

/** A warning about a scanned code, shown under the address. */
sealed interface ScanNote {
    /** The code names another network; the address works on Arc, but the recipient may expect funds elsewhere. */
    data class OtherNetwork(val chainId: Long) : ScanNote

    /** The code asks for a token the wallet can't send yet; only USDC will be sent. */
    data object OtherToken : ScanNote

    /** Nothing in the code looked like an address. */
    data object NotAnAddress : ScanNote
}

enum class AmountError { NotANumber, Zero, MoreThanBalance, NotEnoughForFee, Network }

sealed interface SendStep {
    data class Recipient(val text: String, val check: RecipientCheck, val scanNote: ScanNote? = null) : SendStep {
        val canContinue: Boolean get() = check in setOf(RecipientCheck.Ok, RecipientCheck.Unverified, RecipientCheck.Own)
    }

    data class Amount(
        val to: EvmAddress,
        val text: String,
        val balance: TokenAmount?,
        val error: AmountError? = null,
        val quoting: Boolean = false,
    ) : SendStep

    /** [preview] arrives a moment after the quote (the dry run talks to the network). */
    data class Review(val quote: TransactionQuote, val preview: TransactionPreview? = null) : SendStep

    data object Sending : SendStep

    data class Done(val amount: TokenAmount, val to: EvmAddress, val result: SendResult.Done) : SendStep

    data class Failed(val result: SendResult.Failed) : SendStep
}

/**
 * Send USDC: recipient → amount → review (with a simulation) → PIN or biometrics → sign → send → done.
 * The phrase is decrypted only for signing and dropped right after.
 */
@HiltViewModel
class SendViewModel @Inject constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val planner: TransactionPlanner,
    private val previewer: TransactionPreviewer,
    private val sender: TransactionSender,
) : ViewModel() {

    private val _step = MutableStateFlow<SendStep>(SendStep.Recipient("", RecipientCheck.Empty))
    val step: StateFlow<SendStep> = _step.asStateFlow()

    val networkName: String get() = rpc.network.name

    val owner: EvmAddress by lazy { checkNotNull(seedVault.address()) { "No wallet" } }

    /** PIN / biometric approval; on success the transaction under review is signed and sent. */
    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        val review = _step.value as? SendStep.Review ?: return@SigningApproval
        _step.value = SendStep.Sending
        _step.value = when (val result = sender.send(phrase, review.quote)) {
            is SendResult.Done -> SendStep.Done(review.quote.value, review.quote.to, result)
            is SendResult.Failed -> SendStep.Failed(result)
        }
    }

    /** Exact amount chosen with "Max" (may have more than 6 decimals); cleared when the user edits the text. */
    private var maxAmount: TokenAmount? = null

    /** Amount from a scanned payment code, filled in on the amount step. */
    private var scannedAmount: TokenAmount? = null

    // --- Recipient ---

    fun onRecipientChanged(text: String) {
        scannedAmount = null
        _step.update { if (it is SendStep.Recipient) SendStep.Recipient(text, checkRecipient(text)) else it }
    }

    /** A scanned QR code: address, maybe an amount, and a warning if it was made for another network or token. */
    fun onScanned(text: String) {
        val payment = PaymentQr.parse(text)
        if (payment == null) {
            _step.update { if (it is SendStep.Recipient) it.copy(scanNote = ScanNote.NotAnAddress) else it }
            return
        }
        val note = when {
            payment.otherToken -> ScanNote.OtherToken
            payment.chainId != null && payment.chainId != rpc.network.chainId -> ScanNote.OtherNetwork(payment.chainId)
            else -> null
        }
        _step.update { if (it is SendStep.Recipient) SendStep.Recipient(payment.address, checkRecipient(payment.address), note) else it }
        scannedAmount = payment.amount?.takeIf { note == null && !it.isZero }
    }

    fun onRecipientContinue() {
        val current = _step.value as? SendStep.Recipient ?: return
        if (!current.canContinue) return
        val to = (Eip55.check(current.text) as Eip55.Result.Valid).address
        maxAmount = null
        _step.update { SendStep.Amount(to = to, text = scannedAmount?.let(::dollarsText).orEmpty(), balance = null) }
        loadBalance()
    }

    private fun checkRecipient(text: String): RecipientCheck {
        if (text.isBlank()) return RecipientCheck.Empty
        return when (val result = Eip55.check(text)) {
            Eip55.Result.BadFormat -> RecipientCheck.BadFormat
            Eip55.Result.BadChecksum -> RecipientCheck.BadChecksum
            is Eip55.Result.Valid -> when {
                result.address == owner -> RecipientCheck.Own
                !result.checksumVerified -> RecipientCheck.Unverified
                else -> RecipientCheck.Ok
            }
        }
    }

    // --- Amount ---

    fun onAmountChanged(text: String) {
        maxAmount = null
        updateAmount { it.copy(text = text, error = null) }
    }

    fun onMax() {
        val current = _step.value as? SendStep.Amount ?: return
        val balance = current.balance ?: return
        updateAmount { it.copy(quoting = true, error = null) }
        viewModelScope.launch {
            try {
                val max = planner.maxSendable(owner, current.to, balance)
                maxAmount = max
                updateAmount { it.copy(text = dollarsText(max), quoting = false, error = if (max.isZero) AmountError.NotEnoughForFee else null) }
            } catch (_: ChainException) {
                updateAmount { it.copy(quoting = false, error = AmountError.Network) }
            }
        }
    }

    fun onAmountContinue() {
        val current = _step.value as? SendStep.Amount ?: return
        if (current.quoting) return
        val balance = current.balance ?: return
        val amount = maxAmount ?: parseDollars(current.text)
        val error = when {
            amount == null -> AmountError.NotANumber
            amount.isZero -> AmountError.Zero
            amount > balance -> AmountError.MoreThanBalance
            else -> null
        }
        if (error != null || amount == null) {
            updateAmount { it.copy(error = error) }
            return
        }
        updateAmount { it.copy(quoting = true, error = null) }
        viewModelScope.launch {
            try {
                val quote = planner.quote(owner, current.to, amount)
                if (!quote.isAffordable(balance)) {
                    updateAmount { it.copy(quoting = false, error = AmountError.NotEnoughForFee) }
                } else {
                    showReview(quote)
                }
            } catch (_: ChainException) {
                updateAmount { it.copy(quoting = false, error = AmountError.Network) }
            }
        }
    }

    private fun showReview(quote: TransactionQuote) {
        _step.value = SendStep.Review(quote)
        viewModelScope.launch {
            val preview = previewer.preview(quote)
            _step.update { if (it is SendStep.Review && it.quote === quote) it.copy(preview = preview) else it }
        }
    }

    private fun loadBalance() {
        viewModelScope.launch {
            try {
                val balance = rpc.nativeBalance(owner)
                updateAmount { it.copy(balance = balance) }
            } catch (_: ChainException) {
                updateAmount { it.copy(error = AmountError.Network) }
            }
        }
    }

    private fun updateAmount(change: (SendStep.Amount) -> SendStep.Amount) {
        _step.update { if (it is SendStep.Amount) change(it) else it }
    }

    // --- Navigation ---

    /** System back. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        when (val current = _step.value) {
            is SendStep.Recipient -> return false
            is SendStep.Amount -> _step.update { SendStep.Recipient(current.to.checksummed, checkRecipient(current.to.checksummed)) }
            is SendStep.Review -> {
                maxAmount = null
                _step.update { SendStep.Amount(current.quote.to, dollarsText(current.quote.value), balance = null) }
                loadBalance()
            }
            SendStep.Sending -> Unit
            is SendStep.Done, is SendStep.Failed -> return false
        }
        return true
    }

    override fun onCleared() = approval.clear()
}
