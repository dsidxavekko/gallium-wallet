package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Talks to the real Arc testnet. Off by default; run with -ParcLive. */
class ArcRpcLiveTest {

    private val rpc = ArcRpc(ArcNetwork.TESTNET, JsonRpcClient(OkHttpClient(), ArcNetwork.TESTNET.rpcUrl))

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("arc.live") == "true")

    @Test
    fun readsBalanceAndGasPrice() = runTest {
        // The USDC system contract itself holds native USDC on testnet.
        val balance = rpc.nativeBalance(Usdc.ERC20_ADDRESS)
        assertEquals(Usdc.NATIVE_DECIMALS, balance.decimals)
        assertTrue(rpc.gasPrice() > BigInteger.ZERO)
    }

    @Test
    fun liveFeeSuggestionAndNonce() = runTest {
        val fees = rpc.feeSuggestion()
        assertTrue(fees.baseFeePerGas > BigInteger.ZERO)
        assertTrue(fees.maxFeePerGas > fees.expectedFeePerGas)
        assertEquals(BigInteger.ZERO, rpc.nonce(EvmAddress("0x000000000000000000000000000000000000dEaD")))
    }

    @Test
    fun plainTransferCostsUnderOneCent() = runTest {
        val from = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        val to = EvmAddress("0x000000000000000000000000000000000000dEaD")
        val gas = rpc.estimateGas(from, to, TokenAmount.zero(Usdc.NATIVE_DECIMALS))
        val fee = Fees.of(gas, rpc.gasPrice())
        println("Live fee for a plain transfer: $gas gas → ${DollarFormat.fee(fee)} (${fee.toBigDecimal().toPlainString()} USDC)")
        assertTrue(fee < TokenAmount.parse("0.01", Usdc.NATIVE_DECIMALS)!!)
    }
}
