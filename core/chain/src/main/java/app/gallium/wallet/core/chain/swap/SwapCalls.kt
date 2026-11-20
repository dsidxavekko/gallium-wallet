package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/** Call data for Uniswap v4 and Permit2. Selectors and layouts are checked against ethers.js in `SwapCallsTest`. */
object SwapCalls {
    const val QUOTE_EXACT_INPUT_SINGLE = "0xaa9d21cb"
    const val PERMIT2_APPROVE = "0x87517c45"
    const val PERMIT2_ALLOWANCE = "0x927da105"
    const val EXECUTE = "0x3593564c"

    /** UniversalRouter command: run a v4 swap. */
    private const val V4_SWAP: Byte = 0x10

    // v4 router actions, in the order they run.
    private const val SWAP_EXACT_IN_SINGLE: Byte = 0x06
    private const val SETTLE_ALL: Byte = 0x0c
    private const val TAKE_ALL: Byte = 0x0f

    private val MAX_UINT128 = BigInteger.ONE.shiftLeft(128) - BigInteger.ONE
    private val MAX_UINT160 = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE
    private const val MAX_UINT48 = (1L shl 48) - 1

    // The router on Arc reads one more word in the swap parameters than the v4-periphery of early 2025 had:
    // `minHopPriceX36`, the least price one hop may give (0 = no per-hop check; `minOut` is what protects the person).
    // Without the word the layout shifts by one slot and the router reverts with no reason (found live, 2026-11-20).
    private val NO_HOP_PRICE_MINIMUM = BigInteger.ZERO

    private fun key(pool: PoolKey) = AbiEncoder.Tuple(
        AbiEncoder.address(pool.currency0),
        AbiEncoder.address(pool.currency1),
        AbiEncoder.uint(pool.fee.toLong()),
        AbiEncoder.uint(pool.tickSpacing.toLong()),
        AbiEncoder.address(pool.hooks),
    )

    private fun uint128(value: BigInteger): AbiEncoder.Value {
        require(value.signum() >= 0 && value <= MAX_UINT128) { "Not a uint128" }
        return AbiEncoder.uint(value)
    }

    /** `V4Quoter.quoteExactInputSingle`: how much comes out for exactly [amountIn] going in. Read with `eth_call`. */
    fun quote(pool: PoolKey, zeroForOne: Boolean, amountIn: BigInteger): ByteArray {
        val params = AbiEncoder.Tuple(key(pool), AbiEncoder.bool(zeroForOne), uint128(amountIn), AbiEncoder.Bytes(ByteArray(0)))
        return Hex.decode(QUOTE_EXACT_INPUT_SINGLE) + AbiEncoder.encode(params)
    }

    /** `Permit2.approve`: lets [spender] pull up to [amount] of [token] until [expiration] (Unix seconds). */
    fun permit2Approve(token: EvmAddress, spender: EvmAddress, amount: BigInteger, expiration: Long): ByteArray {
        require(amount.signum() >= 0 && amount <= MAX_UINT160) { "Not a uint160" }
        require(expiration in 0..MAX_UINT48) { "Not a uint48" }
        return Abi.call(PERMIT2_APPROVE, Abi.word(token), Abi.word(spender), Abi.word(amount), Abi.word(BigInteger.valueOf(expiration)))
    }

    /** `Permit2.allowance(owner, token, spender)` → (amount, expiration, nonce). */
    fun permit2Allowance(owner: EvmAddress, token: EvmAddress, spender: EvmAddress): ByteArray =
        Abi.call(PERMIT2_ALLOWANCE, Abi.word(owner), Abi.word(token), Abi.word(spender))

    /**
     * `UniversalRouter.execute` with one v4 swap: sell exactly [amountIn] of the pool token [selling] and take at
     * least [minOut] of the other, or revert. [deadline] is Unix seconds.
     */
    fun swap(pool: PoolKey, selling: EvmAddress, amountIn: BigInteger, minOut: BigInteger, deadline: Long): ByteArray {
        val zeroForOne = pool.zeroForOne(selling)
        val buying = if (zeroForOne) pool.currency1 else pool.currency0
        val actions = byteArrayOf(SWAP_EXACT_IN_SINGLE, SETTLE_ALL, TAKE_ALL)
        val params = listOf(
            AbiEncoder.encode(
                AbiEncoder.Tuple(key(pool), AbiEncoder.bool(zeroForOne), uint128(amountIn), uint128(minOut), AbiEncoder.uint(NO_HOP_PRICE_MINIMUM), AbiEncoder.Bytes(ByteArray(0))),
            ),
            AbiEncoder.encode(AbiEncoder.address(selling), AbiEncoder.uint(amountIn)),
            AbiEncoder.encode(AbiEncoder.address(buying), AbiEncoder.uint(minOut)),
        )
        val input = AbiEncoder.encode(AbiEncoder.Bytes(actions), AbiEncoder.BytesArray(params))
        return Hex.decode(EXECUTE) + AbiEncoder.encode(
            AbiEncoder.Bytes(byteArrayOf(V4_SWAP)),
            AbiEncoder.BytesArray(listOf(input)),
            AbiEncoder.uint(deadline),
        )
    }
}
