package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import javax.inject.Inject

/**
 * A transaction priced and ready to sign: a native USDC [value] (18 decimals) and optional call [data].
 * A plain USDC transfer has empty data; revoking an approval sends no value and an `approve(spender, 0)` call.
 */
class TransactionQuote(
    val chainId: Long,
    val from: EvmAddress,
    val to: EvmAddress,
    val value: TokenAmount,
    val data: ByteArray,
    val nonce: BigInteger,
    val gasLimit: BigInteger,
    val fees: FeeSuggestion,
) {
    init {
        require(value.decimals == Usdc.NATIVE_DECIMALS) { "Transaction value must be native USDC" }
    }

    /** What the fee will most likely be. Shown together with [maxFee], which is what the signature allows. */
    val expectedFee: TokenAmount get() = Fees.of(gasLimit, fees.expectedFeePerGas)

    /** The most the fee can be; the balance must cover it on top of [value]. */
    val maxFee: TokenAmount get() = Fees.of(gasLimit, fees.maxFeePerGas)

    val maxTotal: TokenAmount get() = value + maxFee

    fun isAffordable(balance: TokenAmount): Boolean = balance >= maxTotal

    fun transaction() = Eip1559Transaction(
        chainId = chainId,
        nonce = nonce,
        maxPriorityFeePerGas = fees.priorityFeePerGas,
        maxFeePerGas = fees.maxFeePerGas,
        gasLimit = gasLimit,
        to = to,
        value = value.units,
        data = data,
    )
}

/**
 * Prices transactions on Arc. USDC is sent natively (not through the ERC-20 `transfer`) because it is
 * the cheapest call — 21,000 gas — and moves the exact same balance.
 */
class TransactionPlanner @Inject constructor(private val rpc: ChainRpc) {

    suspend fun quote(
        from: EvmAddress,
        to: EvmAddress,
        value: TokenAmount,
        data: ByteArray = ByteArray(0),
    ): TransactionQuote {
        val estimate = rpc.estimateGas(from, to, value, data)
        val gasLimit = gasLimitFor(estimate)
        val fees = rpc.feeSuggestion()
        // Checked here as well as in ArcRpc: any other ChainRpc (a future own server) gets the same ceiling.
        Fees.ensureReasonable(gasLimit, fees)
        return TransactionQuote(
            chainId = rpc.network.chainId,
            from = from,
            to = to,
            value = value,
            data = data,
            nonce = rpc.nonce(from),
            gasLimit = gasLimit,
            fees = fees,
        )
    }

    /**
     * Sending [amount] of [asset] to [to]. USDC goes natively; EURC and USYC through their contract's
     * `transfer`, so the transaction itself carries no USDC and the fee is the only USDC it costs.
     * A [note] (see `NoteCipher`) goes in the data: on its own for USDC, after the `transfer` call for the tokens.
     */
    suspend fun quoteTransfer(from: EvmAddress, to: EvmAddress, asset: Asset, amount: TokenAmount, note: ByteArray? = null): TransactionQuote {
        require(amount.decimals == asset.decimals) { "Amount must be in ${asset.symbol} units" }
        return when (asset) {
            Asset.USDC -> quote(from, to, amount, note ?: ByteArray(0))
            // A note follows the call: the token reads its two arguments and ignores what comes after them.
            else -> quote(from, rpc.network.tokenOf(asset), TokenAmount.zero(Usdc.NATIVE_DECIMALS), Erc20.transfer(to, amount.units) + (note ?: ByteArray(0)))
        }
    }

    /** For a plain USDC transfer (with [data], such as a note, if it carries any): the whole balance minus the most the fee can cost; zero if the fee alone doesn't fit. */
    suspend fun maxSendable(from: EvmAddress, to: EvmAddress, balance: TokenAmount, data: ByteArray = ByteArray(0)): TokenAmount {
        val probe = quote(from, to, TokenAmount.zero(Usdc.NATIVE_DECIMALS), data)
        val rest = balance.units - probe.maxFee.units
        return TokenAmount(rest.max(BigInteger.ZERO), Usdc.NATIVE_DECIMALS)
    }

    companion object {
        /** Plain transfers use exactly 21,000 gas; anything else (a contract on the other end) gets 20% headroom. */
        fun gasLimitFor(estimate: BigInteger): BigInteger =
            if (estimate <= Fees.NATIVE_TRANSFER_GAS) estimate else estimate * BigInteger.valueOf(12) / BigInteger.TEN
    }
}
