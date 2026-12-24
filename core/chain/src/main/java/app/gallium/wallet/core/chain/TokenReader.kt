package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** Symbol and decimals of an ERC-20 token, read from the token contract itself. */
data class TokenInfo(val symbol: String?, val decimals: Int?)

@Singleton
class TokenReader @Inject constructor(private val rpc: ChainRpc) {

    private val cache = ConcurrentHashMap<EvmAddress, TokenInfo>()

    /**
     * Never throws for a misbehaving contract: unknown fields come back as null. Only what the contract itself
     * answered is remembered; after a failed read (no connection, a busy node) the token is asked again next time.
     */
    suspend fun info(token: EvmAddress): TokenInfo {
        cache[token]?.let { return it }
        var answered = true
        suspend fun read(selector: String): ByteArray? = try {
            rpc.call(token, Hex.decode(selector))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A revert is the contract's own answer; anything else says nothing about the token.
            if ((e as? ChainException)?.revertData == null) answered = false
            null
        }
        val symbol = read(Erc20.SYMBOL)?.let { runCatching { Abi.string(it) }.getOrNull() }
            ?.let { ForeignText.clean(it, MAX_SYMBOL_LENGTH) }
        val decimals = read(Erc20.DECIMALS)?.let { runCatching { Abi.uint(it.copyOf(Abi.WORD)) }.getOrNull() }
            ?.takeIf { it.bitLength() <= 8 }?.toInt()?.takeIf { it <= TokenAmount.MAX_DECIMALS }
            // Circle's ERC-20 interfaces all use 6: raw units on screen would read as a million times more.
            ?: Usdc.ERC20_DECIMALS.takeIf { !answered && rpc.network.assetOf(token) != null }
        return TokenInfo(symbol, decimals).also { if (answered) cache[token] = it }
    }

    private companion object {
        /** A scam token can name itself anything; keep it short so it can't fake a sentence on screen. */
        const val MAX_SYMBOL_LENGTH = 12
    }
}
