package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import javax.inject.Inject

/** A native USDC transfer, priced and ready to sign. All amounts are native USDC (18 decimals). */
class UsdcTransferQuote(
    val chainId: Long,
    val from: EvmAddress,
    val to: EvmAddress,
    val amount: TokenAmount,
    val nonce: BigInteger,
    val gasLimit: BigInteger,
    val fees: FeeSuggestion,
) {
    init {
        require(amount.decimals == Usdc.NATIVE_DECIMALS) { "Transfer amount must be native USDC" }
    }

    /** What the fee will most likely be — shown to the user. */
    val expectedFee: TokenAmount get() = Fees.of(gasLimit, fees.expectedFeePerGas)

    /** The most the fee can be; the balance must cover it on top of [amount]. */
    val maxFee: TokenAmount get() = Fees.of(gasLimit, fees.maxFeePerGas)

    val maxTotal: TokenAmount get() = amount + maxFee

    fun isAffordable(balance: TokenAmount): Boolean = balance >= maxTotal

    fun transaction() = Eip1559Transaction(
        chainId = chainId,
        nonce = nonce,
        maxPriorityFeePerGas = fees.priorityFeePerGas,
        maxFeePerGas = fees.maxFeePerGas,
        gasLimit = gasLimit,
        to = to,
        value = amount.units,
    )
}

/**
 * Plans native USDC transfers on Arc. Native (not the ERC-20 `transfer`) because it is the cheapest
 * call — 21,000 gas — and moves the exact same balance.
 */
class UsdcTransfers @Inject constructor(private val rpc: ChainRpc) {

    suspend fun quote(from: EvmAddress, to: EvmAddress, amount: TokenAmount): UsdcTransferQuote {
        val estimate = rpc.estimateGas(from, to, amount)
        return UsdcTransferQuote(
            chainId = rpc.network.chainId,
            from = from,
            to = to,
            amount = amount,
            nonce = rpc.nonce(from),
            gasLimit = gasLimitFor(estimate),
            fees = rpc.feeSuggestion(),
        )
    }

    /** The whole balance minus the most the fee can cost; zero if the fee alone doesn't fit. */
    suspend fun maxSendable(from: EvmAddress, to: EvmAddress, balance: TokenAmount): TokenAmount {
        val probe = quote(from, to, TokenAmount.zero(Usdc.NATIVE_DECIMALS))
        val rest = balance.units - probe.maxFee.units
        return TokenAmount(rest.max(BigInteger.ZERO), Usdc.NATIVE_DECIMALS)
    }

    companion object {
        /** Plain transfers use exactly 21,000 gas; anything else (a contract on the other end) gets 20% headroom. */
        fun gasLimitFor(estimate: BigInteger): BigInteger =
            if (estimate <= Fees.NATIVE_TRANSFER_GAS) estimate else estimate * BigInteger.valueOf(12) / BigInteger.TEN
    }
}
