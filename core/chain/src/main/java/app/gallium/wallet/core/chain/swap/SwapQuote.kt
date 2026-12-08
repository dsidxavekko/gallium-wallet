package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import javax.inject.Inject

/**
 * What a swap would do right now. All amounts are in the assets' own units ([Asset.decimals]); the pool itself
 * only knows 6-decimal ERC-20 amounts, so USDC is converted through [Usdc] on the way in and out.
 * [minOut] is the least the swap accepts: if the price moves further, the transaction fails and nothing is swapped.
 */
data class SwapQuote(
    val pay: Asset,
    val get: Asset,
    val amountIn: TokenAmount,
    val amountOut: TokenAmount,
    val minOut: TokenAmount,
) {
    /** What one unit of [pay] buys, in [get] (display only). */
    val rate: BigDecimal
        get() = amountOut.toBigDecimal().divide(amountIn.toBigDecimal(), MathContext.DECIMAL64)
}

/** Reads the pool's price with the v4 Quoter (a plain `eth_call`: nothing is sent, nothing is signed). */
class SwapQuoter @Inject constructor(private val rpc: ChainRpc) {

    suspend fun quote(pay: Asset, amountIn: TokenAmount): SwapQuote {
        val get = requireNotNull(pay.swapPartner()) { "${pay.symbol} can't be swapped" }
        require(amountIn.decimals == pay.decimals && !amountIn.isZero) { "Amount must be in ${pay.symbol} units and above zero" }
        val contracts = checkNotNull(rpc.network.swap) { "No swap on ${rpc.network.name}" }
        val pool = PoolKey.usdcEurc(rpc.network.eurc)
        val sold = poolUnits(pay, amountIn)
        require(sold.signum() > 0) { "Amount is below one millionth" }
        val result = rpc.call(contracts.quoter, SwapCalls.quote(pool, pool.zeroForOne(rpc.network.tokenOf(pay)), sold))
        // The quoter answers (amountOut, gasEstimate): two words. Anything shorter isn't that answer.
        if (result.size < 2 * 32) throw ChainException("Unexpected quoter answer")
        val out = BigInteger(1, result.copyOfRange(0, 32))
        // Two stablecoins: a dollar buys well under ten euros and the other way round. A reply far beyond that is a
        // broken or hostile quoter, never a price to show.
        if (out > sold.multiply(BigInteger.valueOf(MAX_OUT_PER_IN))) throw ChainException("Unexpected quoter answer")
        // Dollars bought come back with 12 more digits; an amount that can't hold them can't be swapped either.
        if (get == Asset.USDC && !Usdc.fitsNative(TokenAmount(out, Usdc.ERC20_DECIMALS))) {
            throw ChainException("Unexpected quoter answer")
        }
        return of(pay, amountIn, out)
    }

    companion object {
        /**
         * Slippage the swap tolerates: 0.2 %. The pool's own fee is 0.05 %, so for two stablecoins this leaves
         * a bot very little to take, and the quote is refreshed right before the swap (see `SwapExecutor`).
         */
        const val SLIPPAGE_BASIS_POINTS = 20

        /** The most pool units out per unit in that a quote may claim (see [quote]). */
        const val MAX_OUT_PER_IN = 10L

        /** The pool's 6-decimal units for [amount] of [asset] (USDC's extra 12 digits are cut off). */
        fun poolUnits(asset: Asset, amount: TokenAmount): BigInteger =
            if (asset == Asset.USDC) Usdc.nativeToErc20(amount).units else amount.units

        /** Builds a quote from the pool's [outUnits] (6 decimals): the minimum is rounded down. */
        fun of(pay: Asset, amountIn: TokenAmount, outUnits: BigInteger): SwapQuote {
            val get = requireNotNull(pay.swapPartner())
            val min = outUnits.multiply(BigInteger.valueOf(10_000L - SLIPPAGE_BASIS_POINTS)).divide(BigInteger.valueOf(10_000))
            fun asAsset(units: BigInteger): TokenAmount {
                val erc20 = TokenAmount(units, Usdc.ERC20_DECIMALS)
                return if (get == Asset.USDC) Usdc.erc20ToNative(erc20) else erc20
            }
            return SwapQuote(pay, get, amountIn, asAsset(outUnits), asAsset(min))
        }
    }
}
