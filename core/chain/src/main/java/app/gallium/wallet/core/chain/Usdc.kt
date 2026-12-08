package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/**
 * USDC on Arc has two faces over one balance:
 * - **native** — the gas token: `eth_getBalance`, transaction `value` and fees use [NATIVE_DECIMALS] (18);
 * - **ERC-20** at [ERC20_ADDRESS] — `balanceOf`, `transfer`, `approve` use [ERC20_DECIMALS] (6).
 *
 * Checked on Arc testnet: `balanceOf(a) == eth_getBalance(a) / 10^12`, rounded down.
 * These two functions are the only place in the app where one becomes the other.
 */
object Usdc {
    const val NATIVE_DECIMALS = 18
    const val ERC20_DECIMALS = 6
    val ERC20_ADDRESS = EvmAddress("0x3600000000000000000000000000000000000000")

    private val SCALE = BigInteger.TEN.pow(NATIVE_DECIMALS - ERC20_DECIMALS)

    /**
     * Native (18) → ERC-20 (6), rounded down. The 12 lower digits are dust the ERC-20 interface can't
     * move, so rounding down never promises money that can't be sent.
     */
    fun nativeToErc20(native: TokenAmount): TokenAmount {
        require(native.decimals == NATIVE_DECIMALS) { "Expected native USDC (18 decimals), got ${native.decimals}" }
        return TokenAmount(native.units / SCALE, ERC20_DECIMALS)
    }

    /** Whether [erc20] still fits in uint256 once scaled to native units (a typed amount can be too big for that). */
    fun fitsNative(erc20: TokenAmount): Boolean {
        require(erc20.decimals == ERC20_DECIMALS) { "Expected ERC-20 USDC (6 decimals), got ${erc20.decimals}" }
        return (erc20.units * SCALE).bitLength() <= 256
    }

    /** ERC-20 (6) → native (18). Always exact; throws for an amount that doesn't fit uint256 then (see [fitsNative]). */
    fun erc20ToNative(erc20: TokenAmount): TokenAmount {
        require(erc20.decimals == ERC20_DECIMALS) { "Expected ERC-20 USDC (6 decimals), got ${erc20.decimals}" }
        return TokenAmount(erc20.units * SCALE, NATIVE_DECIMALS)
    }

    /** The part of a native balance below 0.000001 USDC — not sendable through the ERC-20 interface. */
    fun dust(native: TokenAmount): TokenAmount {
        require(native.decimals == NATIVE_DECIMALS) { "Expected native USDC (18 decimals), got ${native.decimals}" }
        return TokenAmount(native.units.mod(SCALE), NATIVE_DECIMALS)
    }
}
