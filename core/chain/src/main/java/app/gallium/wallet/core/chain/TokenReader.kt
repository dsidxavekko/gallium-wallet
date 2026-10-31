package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Symbol and decimals of an ERC-20 token, read from the token contract itself. */
data class TokenInfo(val symbol: String?, val decimals: Int?)

@Singleton
class TokenReader @Inject constructor(private val rpc: ChainRpc) {

    private val cache = ConcurrentHashMap<EvmAddress, TokenInfo>()

    /** Never throws for a misbehaving contract: unknown fields come back as null. */
    suspend fun info(token: EvmAddress): TokenInfo {
        cache[token]?.let { return it }
        val symbol = runCatching { Abi.string(rpc.call(token, Hex.decode(Erc20.SYMBOL))) }.getOrNull()
            ?.take(MAX_SYMBOL_LENGTH)?.filter { !it.isISOControl() }?.ifBlank { null }
        val decimals = runCatching { Abi.uint(rpc.call(token, Hex.decode(Erc20.DECIMALS)).copyOf(Abi.WORD)) }.getOrNull()
            ?.takeIf { it.bitLength() <= 8 }?.toInt()?.takeIf { it <= TokenAmount.MAX_DECIMALS }
        return TokenInfo(symbol, decimals).also { cache[token] = it }
    }

    private companion object {
        /** A scam token can name itself anything; keep it short so it can't fake a sentence on screen. */
        const val MAX_SYMBOL_LENGTH = 12
    }
}
