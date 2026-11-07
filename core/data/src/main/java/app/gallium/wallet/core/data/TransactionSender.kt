package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class SendFailure {
    /** The node refused it, or signing failed: nothing left the wallet. */
    NotSent,

    /** It got into a block but failed; only the fee was spent. */
    Reverted,

    /** The connection broke while sending: it may or may not have gone out. */
    Unknown,
}

sealed interface SendResult {
    /** [confirmed] is false when the receipt didn't arrive within a few seconds (accepted, not yet seen in a block). */
    data class Done(val hash: String, val explorerUrl: String, val confirmed: Boolean) : SendResult

    data class Failed(val reason: SendFailure, val explorerUrl: String?) : SendResult
}

/** Signs a priced transaction, sends it, and waits briefly for Arc's sub-second finality. */
class TransactionSender @Inject constructor(
    private val signer: TransactionSigner,
    private val rpc: ChainRpc,
) {
    suspend fun send(phrase: SeedPhrase, quote: TransactionQuote): SendResult {
        val signed = sign(phrase, quote) ?: return SendResult.Failed(SendFailure.NotSent, explorerUrl = null)
        return broadcast(signed)
    }

    /**
     * Signs only: nothing leaves the device. Null if signing failed. Lets a screen drop the phrase
     * right away and hold the signed bytes for a moment (the send countdown) before [broadcast].
     */
    suspend fun sign(phrase: SeedPhrase, quote: TransactionQuote): SignedTransaction? = try {
        withContext(Dispatchers.Default) { signer.sign(phrase, quote.from, quote.transaction()) }
    } catch (_: Exception) {
        null
    }

    /** Sends an already signed transaction and waits briefly for its receipt. */
    suspend fun broadcast(signed: SignedTransaction): SendResult {
        val explorerUrl = "${rpc.network.explorerUrl}/tx/${signed.hash}"
        try {
            rpc.sendRawTransaction(signed.raw)
        } catch (e: ChainException) {
            // A JSON-RPC error means the node refused it; a dropped connection leaves it unknown.
            return if (e.rejectedByNode) {
                SendResult.Failed(SendFailure.NotSent, explorerUrl = null)
            } else {
                SendResult.Failed(SendFailure.Unknown, explorerUrl)
            }
        }
        return when (waitForReceipt(signed.hash)) {
            ReceiptStatus.Failed -> SendResult.Failed(SendFailure.Reverted, explorerUrl)
            ReceiptStatus.Success -> SendResult.Done(signed.hash, explorerUrl, confirmed = true)
            null -> SendResult.Done(signed.hash, explorerUrl, confirmed = false)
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

    private companion object {
        const val RECEIPT_POLLS = 10
        const val RECEIPT_POLL_MILLIS = 500L
    }
}
