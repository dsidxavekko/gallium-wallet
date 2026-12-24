package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainClockTest {

    private class Clock(val blockTime: Long) : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun latestBlockTime(): Long = blockTime
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus = error("unused")
    }

    private fun device() = System.currentTimeMillis() / 1000

    @Test
    fun aChainSomewhatAheadOfThePhoneIsFollowed() = runTest {
        val chain = device() + MAX_CHAIN_LEAD_SECONDS - 60
        assertEquals(chain, Clock(chain).nowSeconds())
    }

    @Test
    fun aNodeFarAheadOfThePhoneIsRefused() = runTest {
        val rpc = Clock(device() + MAX_CHAIN_LEAD_SECONDS + 60)
        assertTrue(runCatching { rpc.nowSeconds() }.exceptionOrNull() is ChainException)
    }
}
