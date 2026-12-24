package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    private val own: OwnTransactions,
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

    /**
     * Sends an already signed transaction and waits briefly for its receipt.
     *
     * Runs to the end even if the caller is cancelled (the screen closed): once the bytes may have left, the
     * bookkeeping (the own-payment count) must happen, and the person must not be told it wasn't sent.
     */
    suspend fun broadcast(signed: SignedTransaction): SendResult = withContext(NonCancellable) {
        val explorerUrl = "${rpc.network.explorerUrl}/tx/${signed.hash}"
        val failure = try {
            rpc.sendRawTransaction(signed.raw)
            null
        } catch (e: ChainException) {
            e
        }
        // A plain refusal ("insufficient funds", "fee too low"): the node never took it, nothing left the wallet. Not so
        // when an earlier attempt went unanswered: that one may have been taken, whatever a later one is told.
        if (failure != null && failure.rejectedByNode && !failure.maybeDelivered && !mayAlreadyBeKnown(failure)) {
            return@withContext SendResult.Failed(SendFailure.NotSent, explorerUrl = null)
        }
        // The hash is known before sending, so the receipt tells the truth even when the reply was lost, or a
        // retried request found the transaction already there ("already known", "nonce too low").
        val status = waitForReceipt(signed.hash)
        if (failure != null && status == null) {
            // "Nonce too low": that nonce is spent. If the node still has no transaction with this hash after the wait,
            // another one took the nonce, and this one can never go out.
            val neverGoesOut = !failure.maybeDelivered && failure.rejectedByNode && nonceTaken(failure) && knows(signed.hash) == false
            return@withContext if (neverGoesOut) {
                SendResult.Failed(SendFailure.NotSent, explorerUrl = null)
            } else {
                SendResult.Failed(SendFailure.Unknown, explorerUrl)
            }
        }
        // Counted so the background watch can tell this payment from one made by someone else. A payment whose
        // fate is unknown is not counted: better a false alarm than a hidden one.
        try {
            own.recordSent()
        } catch (_: IOException) {
            // The count is only for alerts: a storage hiccup must not turn a sent payment into an error.
        }
        when (status) {
            ReceiptStatus.Failed -> SendResult.Failed(SendFailure.Reverted, explorerUrl)
            ReceiptStatus.Success -> SendResult.Done(signed.hash, explorerUrl, confirmed = true)
            null -> SendResult.Done(signed.hash, explorerUrl, confirmed = false)
        }
    }

    /** Errors a node gives for a transaction it already has: the first attempt may have got through. */
    private fun mayAlreadyBeKnown(e: ChainException): Boolean {
        val message = e.message.orEmpty().lowercase()
        return ALREADY_KNOWN.any { it in message }
    }

    private fun nonceTaken(e: ChainException): Boolean = NONCE_TOO_LOW in e.message.orEmpty().lowercase()

    /** Whether the node has [hash]; null if it can't tell or can't be asked (then nothing is concluded). */
    private suspend fun knows(hash: String): Boolean? = try {
        rpc.knowsTransaction(hash)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** At most [RECEIPT_WAIT_MILLIS] in all, however slow each request is. */
    private suspend fun waitForReceipt(hash: String): ReceiptStatus? = withTimeoutOrNull(RECEIPT_WAIT_MILLIS) {
        var status: ReceiptStatus? = null
        while (status == null) {
            status = try {
                rpc.receiptStatus(hash)
            } catch (e: CancellationException) {
                throw e // the time is up
            } catch (_: Exception) {
                null
            }
            if (status == null) delay(RECEIPT_POLL_MILLIS)
        }
        status
    }

    private companion object {
        const val RECEIPT_WAIT_MILLIS = 5_000L
        const val RECEIPT_POLL_MILLIS = 500L
        const val NONCE_TOO_LOW = "nonce too low"
        val ALREADY_KNOWN = listOf("already known", "known transaction", NONCE_TOO_LOW, "already imported")
    }
}
