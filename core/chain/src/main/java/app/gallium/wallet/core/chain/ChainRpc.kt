package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/**
 * Reads from and sends to the Arc chain. An interface so the source can later be the user's own server.
 * All USDC amounts here are native (18 decimals) — convert only through [Usdc].
 */
interface ChainRpc {
    val network: ArcNetwork

    /** USDC balance as the gas token sees it, 18 decimals. */
    suspend fun nativeBalance(address: EvmAddress): TokenAmount

    /** Current price of one unit of gas, in native USDC units (18 decimals). */
    suspend fun gasPrice(): BigInteger

    /** Gas a call would use. [value] is native USDC. */
    suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray = ByteArray(0)): BigInteger
}
