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

/** EIP-1559 gas prices, in native USDC units (18 decimals) per gas. */
data class FeeSuggestion(val baseFeePerGas: BigInteger, val priorityFeePerGas: BigInteger) {
    init {
        require(baseFeePerGas.signum() >= 0 && priorityFeePerGas.signum() >= 0) { "Gas prices can't be negative" }
    }

    /** The most we agree to pay per gas: room for the base fee to double before the transaction lands. */
    val maxFeePerGas: BigInteger get() = baseFeePerGas.shiftLeft(1) + priorityFeePerGas

    /** What one gas will most likely cost. */
    val expectedFeePerGas: BigInteger get() = baseFeePerGas + priorityFeePerGas
}
