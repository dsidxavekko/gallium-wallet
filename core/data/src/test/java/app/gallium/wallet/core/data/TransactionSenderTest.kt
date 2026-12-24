package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionSenderTest {

    private val from = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val phrase = SeedPhrase.parse("test test test test test test test test test test test junk")!!
    private val hash = "0x" + "ab".repeat(32)
    private val explorer = "https://explorer.testnet.arc.io/tx/$hash"
    private val quote = TransactionQuote(
        5_042_002, from, to, TokenAmount(BigInteger.TEN.pow(18), 18), ByteArray(0),
        BigInteger.ZERO, BigInteger.valueOf(21_000), FeeSuggestion(BigInteger.ONE, BigInteger.ONE),
    )

    private class Own(val fail: Boolean = false) : OwnTransactions {
        var count = 0
        override suspend fun recordSent() {
            if (fail) throw IOException("disk full")
            count++
        }
    }

    private var own = Own()

    /** Same name as the class on purpose: the tests below build a sender with the counter already plugged in. */
    @Suppress("TestFunctionName")
    private fun TransactionSender(signer: TransactionSigner, rpc: ChainRpc) = TransactionSender(signer, rpc, own)

    private class Signer(val fail: Boolean = false) : TransactionSigner {
        var signedFrom: EvmAddress? = null
        override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction {
            if (fail) error("boom")
            signedFrom = expectedFrom
            return SignedTransaction(byteArrayOf(0x02), "0x" + "ab".repeat(32))
        }
    }

    private class Rpc(
        val send: () -> String = { "0x" + "ab".repeat(32) },
        val receipts: MutableList<ReceiptStatus?> = mutableListOf(ReceiptStatus.Success),
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun sendRawTransaction(raw: ByteArray) = send()
        override suspend fun receiptStatus(hash: String) = if (receipts.size > 1) receipts.removeAt(0) else receipts.firstOrNull()
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
    }

    @Test
    fun confirmedSend() = runTest {
        val signer = Signer()
        val result = TransactionSender(signer, Rpc(receipts = mutableListOf(null, null, ReceiptStatus.Success))).send(phrase, quote)
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), result)
        assertEquals(from, signer.signedFrom)
    }

    @Test
    fun acceptedButNotYetInABlock() = runTest {
        val result = TransactionSender(Signer(), Rpc(receipts = mutableListOf(null))).send(phrase, quote)
        assertEquals(SendResult.Done(hash, explorer, confirmed = false), result)
    }

    @Test
    fun revertedOnChain() = runTest {
        val result = TransactionSender(Signer(), Rpc(receipts = mutableListOf(ReceiptStatus.Failed))).send(phrase, quote)
        assertEquals(SendResult.Failed(SendFailure.Reverted, explorer), result)
    }

    @Test
    fun nodeRefusalMeansNothingWasSent() = runTest {
        val rpc = Rpc(send = { throw ChainException("RPC error", rejectedByNode = true) })
        val result = TransactionSender(Signer(), rpc).send(phrase, quote) as SendResult.Failed
        assertEquals(SendFailure.NotSent, result.reason)
        assertNull(result.explorerUrl)
    }

    @Test
    fun droppedConnectionIsUnknown() = runTest {
        val rpc = Rpc(send = { throw ChainException("Network error") }, receipts = mutableListOf(null))
        assertEquals(SendResult.Failed(SendFailure.Unknown, explorer), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun droppedConnectionButTheReceiptIsThere() = runTest {
        // The request reached the node, only the reply was lost: the receipt by the known hash tells the truth.
        val rpc = Rpc(send = { throw ChainException("Network error") }, receipts = mutableListOf(null, ReceiptStatus.Success))
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), rpc).send(phrase, quote))
        assertEquals(1, own.count)
    }

    @Test
    fun alreadyKnownWithAReceiptIsDone() = runTest {
        // OkHttp retried after a lost reply; the first attempt went through.
        val rpc = Rpc(send = { throw ChainException("RPC error in eth_sendRawTransaction: already known", rejectedByNode = true) })
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun nonceTooLowWithoutAReceiptIsUnknownWhenTheNodeCannotTell() = runTest {
        val rpc = Rpc(send = { throw ChainException("RPC error in eth_sendRawTransaction: nonce too low", rejectedByNode = true) }, receipts = mutableListOf(null))
        assertEquals(SendResult.Failed(SendFailure.Unknown, explorer), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun nonceTooLowForATransactionTheNodeDoesNotKnowIsNotSent() = runTest {
        // Another transaction took the nonce while this one waited (PIN, countdown): this one can never go out.
        val base = Rpc(send = { throw ChainException("RPC error in eth_sendRawTransaction: nonce too low", rejectedByNode = true) }, receipts = mutableListOf(null))
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = false
        }
        assertEquals(SendResult.Failed(SendFailure.NotSent, null), TransactionSender(Signer(), rpc).send(phrase, quote))
        assertEquals(0, own.count)
    }

    @Test
    fun nonceTooLowForATransactionTheNodeKnowsWaitsForItsReceipt() = runTest {
        // The nonce was taken by this very transaction (an earlier attempt got through).
        val base = Rpc(send = { throw ChainException("RPC error in eth_sendRawTransaction: nonce too low", rejectedByNode = true) })
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = true
        }
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun nonceTooLowWhenTheLookupFailsStaysUnknown() = runTest {
        val base = Rpc(send = { throw ChainException("RPC error in eth_sendRawTransaction: nonce too low", rejectedByNode = true) }, receipts = mutableListOf(null))
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = throw ChainException("Network error")
        }
        assertEquals(SendResult.Failed(SendFailure.Unknown, explorer), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun waitingForTheReceiptIsCappedAtFiveSeconds() = runTest {
        val rpc = object : ChainRpc by Rpc() {
            override suspend fun receiptStatus(hash: String): ReceiptStatus? {
                delay(30_000) // a request hanging until the network timeout
                return ReceiptStatus.Success
            }
        }
        val start = testScheduler.currentTime
        assertEquals(SendResult.Done(hash, explorer, confirmed = false), TransactionSender(Signer(), rpc).send(phrase, quote))
        assertTrue(testScheduler.currentTime - start <= 5_000)
    }

    @Test
    fun closingTheScreenDoesNotCutTheSendingShort() = runTest {
        val sender = TransactionSender(Signer(), Rpc(receipts = mutableListOf(null, null, ReceiptStatus.Success)))
        val signed = sender.sign(phrase, quote)!!
        val job = launch { sender.broadcast(signed) }
        runCurrent()
        job.cancel()
        job.join()
        // The payment went out, so it is counted even though nobody waits for the result any more.
        assertEquals(1, own.count)
    }

    @Test
    fun signingFailureMeansNothingWasSent() = runTest {
        assertEquals(SendResult.Failed(SendFailure.NotSent, null), TransactionSender(Signer(fail = true), Rpc()).send(phrase, quote))
    }

    @Test
    fun signingAloneSendsNothing() = runTest {
        var sent = 0
        val sender = TransactionSender(Signer(), Rpc(send = { sent++; hash }))
        val signed = sender.sign(phrase, quote)!!
        assertEquals(hash, signed.hash)
        assertEquals(0, sent)
        // The signed bytes go out later, as they are.
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), sender.broadcast(signed))
        assertEquals(1, sent)
    }

    @Test
    fun signingFailureGivesNoTransaction() = runTest {
        assertNull(TransactionSender(Signer(fail = true), Rpc()).sign(phrase, quote))
    }

    // --- counting the app's own payments (for suspicious-activity alerts) ---

    @Test
    fun anAcceptedPaymentIsCounted() = runTest {
        TransactionSender(Signer(), Rpc()).send(phrase, quote)
        assertEquals(1, own.count)
    }

    @Test
    fun aPaymentTheNodeRefusedIsNotCounted() = runTest {
        TransactionSender(Signer(), Rpc(send = { throw ChainException("RPC error", rejectedByNode = true) })).send(phrase, quote)
        assertEquals(0, own.count)
    }

    @Test
    fun aPaymentWhoseFateIsUnknownIsNotCounted() = runTest {
        // Better a false alarm later than a hidden one.
        TransactionSender(Signer(), Rpc(send = { throw ChainException("Network error") }, receipts = mutableListOf(null))).send(phrase, quote)
        assertEquals(0, own.count)
    }

    @Test
    fun signingAndFailedSigningAreNotCounted() = runTest {
        TransactionSender(Signer(), Rpc()).sign(phrase, quote)
        TransactionSender(Signer(fail = true), Rpc()).send(phrase, quote)
        assertEquals(0, own.count)
    }

    @Test
    fun aStorageHiccupWhileCountingDoesNotSpoilASentPayment() = runTest {
        own = Own(fail = true)
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), Rpc()).send(phrase, quote))
    }

    // --- an earlier attempt went unanswered ---

    private fun refusedAfterALostReply(message: String = "rate limit exceeded") =
        ChainException("RPC error in eth_sendRawTransaction: $message", rejectedByNode = true, maybeDelivered = true)

    @Test
    fun aRefusalAfterALostReplyWithAReceiptIsDone() = runTest {
        val rpc = Rpc(send = { throw refusedAfterALostReply() }, receipts = mutableListOf(null, ReceiptStatus.Success))
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), rpc).send(phrase, quote))
        assertEquals(1, own.count)
    }

    @Test
    fun aRefusalAfterALostReplyWithoutAReceiptIsUnknown() = runTest {
        val base = Rpc(send = { throw refusedAfterALostReply() }, receipts = mutableListOf(null))
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = false
        }
        assertEquals(SendResult.Failed(SendFailure.Unknown, explorer), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun nonceTooLowAfterALostReplyIsNeverNotSent() = runTest {
        val base = Rpc(send = { throw refusedAfterALostReply("nonce too low") }, receipts = mutableListOf(null))
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = false
        }
        assertEquals(SendResult.Failed(SendFailure.Unknown, explorer), TransactionSender(Signer(), rpc).send(phrase, quote))
    }

    @Test
    fun nonceTooLowWithALateReceiptIsDone() = runTest {
        // The node asked about the hash is a block behind: it doesn't have the transaction yet.
        val base = Rpc(
            send = { throw ChainException("RPC error in eth_sendRawTransaction: nonce too low", rejectedByNode = true) },
            receipts = mutableListOf(null, null, ReceiptStatus.Success),
        )
        val rpc = object : ChainRpc by base {
            override suspend fun knowsTransaction(hash: String): Boolean = false
        }
        assertEquals(SendResult.Done(hash, explorer, confirmed = true), TransactionSender(Signer(), rpc).send(phrase, quote))
    }
}
