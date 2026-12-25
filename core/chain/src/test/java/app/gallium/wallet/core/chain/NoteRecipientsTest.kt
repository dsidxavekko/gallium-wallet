package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import app.gallium.wallet.core.crypto.SignedTransactionFields
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The signed transaction is ethers.js output for the key 0x11…11, whose address is 0x19E7…Ff2A. */
class NoteRecipientsTest {
    private val alice = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val stranger = EvmAddress.fromAnyCase("0x" + "ab".repeat(20))
    private val alicePublic = "034f355bdcb7cc0af728ef3cceb9615d90684bb5b2ca5f859ab0f0b704075871aa"
    private val hashA = "0x" + "aa".repeat(32)
    private val hashB = "0x" + "bb".repeat(32)

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val signed = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = hex("1563915e194d8cfba1943570603f7606a3115508"), value = BigInteger("500000000000000000"),
        data = hex("474e01deadbeef"), hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    private fun tx(hash: String, from: EvmAddress) = ExplorerTx(
        hash, from, stranger, TokenAmount.zero(18), ByteArray(0), TokenAmount.zero(18), false, 1_700_000_000, null,
    )

    private class Rpc(
        val byHash: Map<String, SignedTransactionFields>,
        var asked: Int = 0,
        val byPlace: Map<Pair<Long, Int>, SignedTransactionFields> = emptyMap(),
    ) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress) = error("unused")
        override suspend fun gasPrice() = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray) = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?) = error("unused")
        override suspend fun code(address: EvmAddress) = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray) = error("unused")
        override suspend fun feeSuggestion() = error("unused")
        override suspend fun nonce(address: EvmAddress) = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray) = error("unused")
        override suspend fun receiptStatus(hash: String) = error("unused")
        override suspend fun signedTransaction(hash: String): SignedTransactionFields? { asked++; return byHash[hash] }
        override suspend fun signedTransactionAt(block: Long, index: Int) = byPlace[block to index]
    }

    private class Explorer(val sent: List<ExplorerTx>, val down: Boolean = false) : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress) = error("unused")
        override suspend fun transactions(address: EvmAddress) = error("unused")
        override suspend fun sentTransactions(address: EvmAddress) = if (down) throw ChainException("down") else sent
        override suspend fun tokenTransfers(address: EvmAddress) = error("unused")
        override suspend fun tokenHolders(token: EvmAddress) = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress) = error("unused")
        override suspend fun isVerified(contract: EvmAddress) = error("unused")
    }

    @Test
    fun findsTheKeyFromARecentTransaction() = runTest {
        val finder = NoteRecipients(Rpc(mapOf(hashA to signed)), Explorer(listOf(tx(hashA, alice))), ArcNetwork.TESTNET)
        val result = finder.keyOf(alice)
        assertEquals(alicePublic, (result as NoteKey.Ready).key.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun skipsATransactionItCannotUseAndTriesTheNext() = runTest {
        val rpc = Rpc(mapOf(hashB to signed)) // hashA is unknown to the node
        val finder = NoteRecipients(rpc, Explorer(listOf(tx(hashA, alice), tx(hashB, alice))), ArcNetwork.TESTNET)
        assertTrue(finder.keyOf(alice) is NoteKey.Ready)
        assertEquals(2, rpc.asked)
    }

    @Test
    fun aForgottenHashIsStillReadFromItsBlock() = runTest {
        val rpc = Rpc(emptyMap(), byPlace = mapOf((100L to 2) to signed))
        val finder = NoteRecipients(rpc, Explorer(listOf(tx(hashA, alice).copy(block = 100, index = 2))), ArcNetwork.TESTNET)
        assertTrue(finder.keyOf(alice) is NoteKey.Ready)
    }

    @Test
    fun aListedTransactionNoNodeShowsIsNotTakenForNeverHavingSentOne() = runTest {
        assertEquals(NoteKey.Unavailable, NoteRecipients(Rpc(emptyMap()), Explorer(listOf(tx(hashA, alice))), ArcNetwork.TESTNET).keyOf(alice))
    }

    @Test
    fun aKeyOnceFoundNeedsNeitherTheExplorerNorTheNode() = runTest {
        val store = MemoryNoteKeys()
        NoteRecipients(Rpc(mapOf(hashA to signed)), Explorer(listOf(tx(hashA, alice))), ArcNetwork.TESTNET, store).keyOf(alice)
        val later = NoteRecipients(Rpc(emptyMap()), Explorer(emptyList(), down = true), ArcNetwork.TESTNET, store)
        assertTrue(later.keyOf(alice) is NoteKey.Ready)
    }

    @Test
    fun theKeyOfAPaymentJustSentIsKept() = runTest {
        val store = MemoryNoteKeys()
        NoteRecipients(Rpc(mapOf(hashA to signed)), Explorer(emptyList()), ArcNetwork.TESTNET, store).remember(alice, hashA)
        assertEquals(alicePublic, store.get(alice)!!.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun aKeyThatIsNotTheRecipientsIsNeverUsed() = runTest {
        // The explorer claims the stranger sent this transaction, but its signature belongs to Alice.
        val finder = NoteRecipients(Rpc(mapOf(hashA to signed)), Explorer(listOf(tx(hashA, stranger))), ArcNetwork.TESTNET)
        assertEquals(NoteKey.NotYet, finder.keyOf(stranger))
    }

    @Test
    fun anAddressThatNeverSentAnythingHasNoKeyYet() = runTest {
        assertEquals(NoteKey.NotYet, NoteRecipients(Rpc(emptyMap()), Explorer(emptyList()), ArcNetwork.TESTNET).keyOf(alice))
    }

    @Test
    fun aBrokenExplorerMeansUnavailableNotACrash() = runTest {
        assertEquals(NoteKey.Unavailable, NoteRecipients(Rpc(emptyMap()), Explorer(emptyList(), down = true), ArcNetwork.TESTNET).keyOf(alice))
    }

    @Test
    fun aNetworkWithoutAnExplorerSaysUnavailableWithoutAsking() = runTest {
        val rpc = Rpc(mapOf(hashA to signed))
        assertEquals(NoteKey.Unavailable, NoteRecipients(rpc, Explorer(listOf(tx(hashA, alice))), ArcNetwork.MAINNET.copy(explorerApiAvailable = false)).keyOf(alice))
        assertEquals(0, rpc.asked)
    }

    @Test
    fun aFoundKeyIsRememberedAndWorksForEncryption() = runTest {
        val rpc = Rpc(mapOf(hashA to signed))
        val finder = NoteRecipients(rpc, Explorer(listOf(tx(hashA, alice))), ArcNetwork.TESTNET)
        val key = (finder.keyOf(alice) as NoteKey.Ready).key
        finder.keyOf(alice)
        assertEquals(1, rpc.asked)
        assertNotNull(NoteCipher.encrypt("hi", key))
        assertNull(NoteCipher.decrypt(NoteCipher.encrypt("hi", key), ByteArray(32) { 1 }.also { it[31] = 2 }))
    }

    @Test
    fun anOlderTransactionGivesTheKeyWhenTheNewestCannot() = runTest {
        // Type 4 (EIP-7702) isn't a shape whose signer can be recovered here.
        val unsupported = SignedTransactionFields(
            type = 4, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.ONE, maxPriorityFeePerGas = null, maxFeePerGas = null,
            gasPrice = null, gasLimit = BigInteger.ONE, to = ByteArray(20), value = BigInteger.ZERO, data = ByteArray(0),
            hasAccessList = false, v = BigInteger.ZERO, r = BigInteger.ONE, s = BigInteger.ONE,
        )
        val newest = (1..5).map { "0x" + "0$it".repeat(32) }
        val rpc = Rpc(newest.associateWith { unsupported } + (hashA to signed))
        val finder = NoteRecipients(rpc, Explorer((newest + hashA).map { tx(it, alice) }), ArcNetwork.TESTNET)
        assertTrue(finder.keyOf(alice) is NoteKey.Ready)
    }
}
