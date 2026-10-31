package app.gallium.wallet.feature.send

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.UsdcTransferQuote
import app.gallium.wallet.core.chain.UsdcTransfers
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.pin.PinBuffer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.crypto.Cipher
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

enum class AmountError { NotANumber, Zero, MoreThanBalance, NotEnoughForFee, Network }

enum class SendFailure {
    /** The network rejected or couldn't be reached before the transaction left — nothing was sent. */
    NotSent,

    /** The transaction got into a block but failed; only the fee was spent. */
    Reverted,

    /** The send call broke midway: it may or may not have gone out. */
    Unknown,
}

sealed interface SendStep {
    data class Recipient(val text: String, val check: RecipientCheck) : SendStep {
        val canContinue: Boolean get() = check in setOf(RecipientCheck.Ok, RecipientCheck.Unverified, RecipientCheck.Own)
    }

    data class Amount(
        val to: EvmAddress,
        val text: String,
        val balance: TokenAmount?,
        val error: AmountError? = null,
        val quoting: Boolean = false,
    ) : SendStep

    data class Review(val quote: UsdcTransferQuote, val biometrics: Boolean) : SendStep

    data class Pin(val quote: UsdcTransferQuote, val entered: Int, val message: PinCheck<Nothing>? = null) : SendStep

    data object Sending : SendStep

    data class Done(val amount: TokenAmount, val to: EvmAddress, val explorerUrl: String, val confirmed: Boolean) : SendStep

    data class Failed(val reason: SendFailure, val explorerUrl: String?) : SendStep
}

/**
 * Send USDC: recipient → amount → review → PIN or biometrics → sign → send → done.
 * The phrase is decrypted only for signing and dropped right after.
 */
@HiltViewModel
class SendViewModel @Inject constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val transfers: UsdcTransfers,
    private val signer: TransactionSigner,
) : ViewModel() {

    private val _step = MutableStateFlow<SendStep>(SendStep.Recipient("", RecipientCheck.Empty))
    val step: StateFlow<SendStep> = _step.asStateFlow()

    val networkName: String get() = rpc.network.name

    private val from: EvmAddress by lazy { checkNotNull(seedVault.address()) { "No wallet" } }
    private val pin = PinBuffer(PinRules.LENGTH)

    /** Exact amount chosen with "Max" (may have more than 6 decimals); cleared when the user edits the text. */
    private var maxAmount: TokenAmount? = null

    // --- Recipient ---

    fun onRecipientChanged(text: String) {
        _step.update { if (it is SendStep.Recipient) SendStep.Recipient(text, checkRecipient(text)) else it }
    }

    /** Text from a QR code; payment links are reduced to their address. */
    fun onScanned(text: String) = onRecipientChanged(addressFromScan(text) ?: text.trim())

    fun onRecipientContinue() {
        val current = _step.value as? SendStep.Recipient ?: return
        if (!current.canContinue) return
        val to = (Eip55.check(current.text) as Eip55.Result.Valid).address
        maxAmount = null
        _step.update { SendStep.Amount(to = to, text = "", balance = null) }
        loadBalance()
    }

    private fun checkRecipient(text: String): RecipientCheck {
        if (text.isBlank()) return RecipientCheck.Empty
        return when (val result = Eip55.check(text)) {
            Eip55.Result.BadFormat -> RecipientCheck.BadFormat
            Eip55.Result.BadChecksum -> RecipientCheck.BadChecksum
            is Eip55.Result.Valid -> when {
                result.address == from -> RecipientCheck.Own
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
                val max = transfers.maxSendable(from, current.to, balance)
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
                val quote = transfers.quote(from, current.to, amount)
                if (!quote.isAffordable(balance)) {
                    updateAmount { it.copy(quoting = false, error = AmountError.NotEnoughForFee) }
                } else {
                    _step.update { SendStep.Review(quote, biometrics = seedVault.isBiometricsEnabled()) }
                }
            } catch (_: ChainException) {
                updateAmount { it.copy(quoting = false, error = AmountError.Network) }
            }
        }
    }

    private fun loadBalance() {
        viewModelScope.launch {
            try {
                val balance = rpc.nativeBalance(from)
                updateAmount { it.copy(balance = balance) }
            } catch (_: ChainException) {
                updateAmount { it.copy(error = AmountError.Network) }
            }
        }
    }

    private fun updateAmount(change: (SendStep.Amount) -> SendStep.Amount) {
        _step.update { if (it is SendStep.Amount) change(it) else it }
    }

    // --- Approve ---

    /** Cipher for the biometric sheet, or null when biometrics are off or were reset (then the PIN is used). */
    fun biometricCipher(): Cipher? {
        val cipher = runCatching { seedVault.biometricCipherForUnlock() }.getOrNull()
        if (cipher == null) usePin()
        return cipher
    }

    fun onBiometricAuthenticated(cipher: Cipher) {
        val review = _step.value as? SendStep.Review ?: return
        viewModelScope.launch {
            val phrase = withContext(Dispatchers.IO) { runCatching { seedVault.readPhraseWithBiometrics(cipher) }.getOrNull() }
            if (phrase == null) usePin() else send(review.quote, phrase)
        }
    }

    fun usePin() {
        val quote = when (val current = _step.value) {
            is SendStep.Review -> current.quote
            is SendStep.Pin -> current.quote
            else -> return
        }
        pin.clear()
        _step.update { SendStep.Pin(quote, entered = 0) }
    }

    fun onPinDigit(digit: Char) {
        val current = _step.value as? SendStep.Pin ?: return
        if (current.message is PinCheck.LockedOut) return
        pin.append(digit)
        _step.update { current.copy(entered = pin.size, message = if (pin.size == 1) null else current.message) }
        if (!pin.isFull) return
        val typed = pin.copy()
        pin.clear()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    seedVault.readPhrase(typed)
                } finally {
                    typed.fill('0')
                }
            }
            when (result) {
                is PinCheck.Ok -> send(current.quote, result.value)
                is PinCheck.Wrong -> _step.update { current.copy(entered = 0, message = result) }
                is PinCheck.LockedOut -> {
                    _step.update { current.copy(entered = 0, message = result) }
                    delay(result.retryInMillis)
                    _step.update { if (it is SendStep.Pin) it.copy(message = null) else it }
                }
            }
        }
    }

    fun onPinBackspace() {
        val current = _step.value as? SendStep.Pin ?: return
        pin.backspace()
        _step.update { current.copy(entered = pin.size) }
    }

    // --- Send ---

    private suspend fun send(quote: UsdcTransferQuote, phrase: SeedPhrase) {
        _step.update { SendStep.Sending }
        val signed = try {
            withContext(Dispatchers.Default) { signer.sign(phrase, from, quote.transaction()) }
        } catch (_: Exception) {
            _step.update { SendStep.Failed(SendFailure.NotSent, explorerUrl = null) }
            return
        }
        val explorerUrl = "${rpc.network.explorerUrl}/tx/${signed.hash}"
        try {
            rpc.sendRawTransaction(signed.raw)
        } catch (e: ChainException) {
            // A JSON-RPC error means the node refused it; a dropped connection leaves it unknown.
            val reason = if (e.rejectedByNode) SendFailure.NotSent else SendFailure.Unknown
            _step.update { SendStep.Failed(reason, explorerUrl.takeIf { reason == SendFailure.Unknown }) }
            return
        }
        // Arc finalizes in under a second: wait briefly for the receipt so "Done" really means done.
        val status = waitForReceipt(signed.hash)
        _step.update {
            if (status == ReceiptStatus.Failed) {
                SendStep.Failed(SendFailure.Reverted, explorerUrl)
            } else {
                SendStep.Done(quote.amount, quote.to, explorerUrl, confirmed = status == ReceiptStatus.Success)
            }
        }
    }

    private suspend fun waitForReceipt(hash: String): ReceiptStatus? {
        repeat(RECEIPT_POLLS) {
            val status = runCatching { rpc.receiptStatus(hash) }.getOrNull()
            if (status != null) return status
            delay(RECEIPT_POLL_MILLIS)
        }
        return null
    }

    // --- Navigation ---

    /** System back. Returns false when the screen should close. */
    fun onBack(): Boolean {
        when (val current = _step.value) {
            is SendStep.Recipient -> return false
            is SendStep.Amount -> _step.update { SendStep.Recipient(current.to.checksummed, checkRecipient(current.to.checksummed)) }
            is SendStep.Review -> {
                maxAmount = null
                _step.update {
                    SendStep.Amount(current.quote.to, dollarsText(current.quote.amount), balance = null)
                }
                loadBalance()
            }
            is SendStep.Pin -> {
                pin.clear()
                _step.update { SendStep.Review(current.quote, biometrics = seedVault.isBiometricsEnabled()) }
            }
            SendStep.Sending -> Unit
            is SendStep.Done, is SendStep.Failed -> return false
        }
        return true
    }

    override fun onCleared() = pin.clear()

    private companion object {
        const val RECEIPT_POLLS = 10
        const val RECEIPT_POLL_MILLIS = 500L
    }
}
