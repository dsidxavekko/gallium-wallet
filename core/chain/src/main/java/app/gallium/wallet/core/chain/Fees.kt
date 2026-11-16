package app.gallium.wallet.core.chain

import java.math.BigInteger

/** On Arc the fee is paid in USDC itself, so a fee is just another USDC amount — no separate gas token. */
object Fees {
    /** Gas used by a plain native USDC transfer. */
    val NATIVE_TRANSFER_GAS: BigInteger = BigInteger.valueOf(21_000)

    /**
     * Ceilings for what a node may tell us to pay. Arc charges about 20 gwei base plus 5 gwei tip per gas, so a plain
     * transfer costs a twentieth of a cent. These limits sit far above that: a healthy network never reaches them, but a
     * compromised or broken node can't talk the wallet into a large fee. Hitting one means "refuse", never "clamp":
     * a clamped fee could leave the transaction stuck, and the person would not know why.
     */
    val MAX_PRICE_PER_GAS: BigInteger = BigInteger.valueOf(1_000) * BigInteger.TEN.pow(9)

    /** The most gas one transaction may ask for. Our largest (a swap) needs a fraction of this. */
    val MAX_GAS_LIMIT: BigInteger = BigInteger.valueOf(2_000_000)

    /** The most one transaction's fee may cost at its maximum: 1 USDC (native, 18 decimals). */
    val MAX_FEE_PER_TRANSACTION: BigInteger = BigInteger.TEN.pow(Usdc.NATIVE_DECIMALS)

    /** Fee in native USDC (18 decimals) for [gasLimit] at [gasPrice]. */
    fun of(gasLimit: BigInteger, gasPrice: BigInteger): TokenAmount {
        require(gasLimit.signum() >= 0 && gasPrice.signum() >= 0) { "Gas can't be negative" }
        return TokenAmount(gasLimit * gasPrice, Usdc.NATIVE_DECIMALS)
    }

    /** Throws [ChainException] if the node's gas prices are beyond [MAX_PRICE_PER_GAS]. */
    fun ensureReasonable(fees: FeeSuggestion) {
        if (fees.baseFeePerGas > MAX_PRICE_PER_GAS || fees.priorityFeePerGas > MAX_PRICE_PER_GAS) {
            throw ChainException("The network asked for an unreasonably high fee")
        }
    }

    /** [ensureReasonable] for the prices, and for the whole transaction: its gas and its worst-case fee. */
    fun ensureReasonable(gasLimit: BigInteger, fees: FeeSuggestion) {
        ensureReasonable(fees)
        if (gasLimit > MAX_GAS_LIMIT) throw ChainException("The network asked for an unreasonable amount of gas")
        if (of(gasLimit, fees.maxFeePerGas).units > MAX_FEE_PER_TRANSACTION) {
            throw ChainException("The network asked for an unreasonably high fee")
        }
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
