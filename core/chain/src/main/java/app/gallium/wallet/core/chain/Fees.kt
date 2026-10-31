package app.gallium.wallet.core.chain

import java.math.BigInteger

/** On Arc the fee is paid in USDC itself, so a fee is just another USDC amount — no separate gas token. */
object Fees {
    /** Gas used by a plain native USDC transfer. */
    val NATIVE_TRANSFER_GAS: BigInteger = BigInteger.valueOf(21_000)

    /** Fee in native USDC (18 decimals) for [gasLimit] at [gasPrice]. */
    fun of(gasLimit: BigInteger, gasPrice: BigInteger): TokenAmount {
        require(gasLimit.signum() >= 0 && gasPrice.signum() >= 0) { "Gas can't be negative" }
        return TokenAmount(gasLimit * gasPrice, Usdc.NATIVE_DECIMALS)
    }
}
