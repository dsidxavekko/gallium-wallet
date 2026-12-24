package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ApprovalEvent
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTokenBalance
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TokenHolder
import app.gallium.wallet.core.chain.TokenReader
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** What the watcher takes from a permission scan, with the real scanner. */
class PermissionReaderTest {

    private val owner = EvmAddress("0x9965507D1a55bcC2695C58ba16FB37d819B0A4dc")
    private val spender = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val stranger = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")

    /** One approval of Circle's USDC and one of a stranger's token; [broken] tokens don't answer. */
    private fun reader(broken: List<EvmAddress> = emptyList()): suspend (EvmAddress) -> Set<PermissionKey> {
        val rpc = object : ChainRpc {
            override val network = ArcNetwork.TESTNET
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                if (to in broken) throw ChainException("offline") else ByteArray(32).also { it[31] = 1 }
            override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
            override suspend fun gasPrice(): BigInteger = error("unused")
            override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
            override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
            override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
            override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
            override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
            override suspend fun code(address: EvmAddress): ByteArray = error("unused")
            override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        }
        val explorer = object : ExplorerApi {
            override suspend fun approvalEvents(owner: EvmAddress) = listOf(
                ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1),
                ApprovalEvent(stranger, spender, 2, 2),
            )
            override suspend fun contractName(address: EvmAddress): String? = null
            override suspend fun transactions(address: EvmAddress): List<ExplorerTx> = error("unused")
            override suspend fun tokenTransfers(address: EvmAddress): List<ExplorerTokenTransfer> = error("unused")
            override suspend fun tokenHolders(token: EvmAddress): List<TokenHolder> = error("unused")
            override suspend fun tokenBalances(owner: EvmAddress): List<ExplorerTokenBalance> = error("unused")
            override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
        }
        return WalletWatcher.permissionReader(AllowanceScanner(explorer, rpc, TokenReader(rpc)))
    }

    @Test
    fun aScanThatCouldNotReadCirclesTokenIsNotALook() {
        val read = reader(listOf(Usdc.ERC20_ADDRESS))
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { read(owner) } }
    }

    @Test
    fun aStrangersBrokenTokenDoesNotStopTheWatch() = runTest {
        assertEquals(setOf(PermissionKey(Usdc.ERC20_ADDRESS, spender, unlimited = false)), reader(listOf(stranger))(owner))
    }
}
