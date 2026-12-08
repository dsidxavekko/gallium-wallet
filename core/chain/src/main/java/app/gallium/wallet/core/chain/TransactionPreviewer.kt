package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import javax.inject.Inject

/**
 * A [Simulation] plus what's needed to say it in words: token symbols/decimals, contract names, and which
 * tokens are Circle's own [assets] (shown as "€25.00" rather than "25 EURC"; look-alike tokens never match).
 * [risks] holds a [TokenReport] for every other token the transaction sends or lets someone spend.
 * [fee] is what the network will most likely charge; [maxFee] is the most the signed transaction allows it to charge.
 */
data class TransactionPreview(
    val simulation: Simulation,
    val fee: TokenAmount,
    val tokens: Map<EvmAddress, TokenInfo>,
    val names: Map<EvmAddress, String>,
    val assets: Map<EvmAddress, Asset> = emptyMap(),
    val risks: Map<EvmAddress, TokenReport> = emptyMap(),
    val maxFee: TokenAmount = fee,
)

class TransactionPreviewer @Inject constructor(
    private val network: ArcNetwork,
    private val simulator: TransactionSimulator,
    private val tokenReader: TokenReader,
    private val explorer: ExplorerApi,
    private val inspector: TokenInspector,
) {
    suspend fun preview(quote: TransactionQuote): TransactionPreview {
        val simulation = simulator.simulate(quote.from, quote.to, quote.value, quote.data)
        val tokens = HashMap<EvmAddress, TokenInfo>()
        val contracts = HashSet<EvmAddress>()
        for (effect in simulation.effects) {
            when (effect) {
                is TxEffect.SendsUsdc -> Unit
                is TxEffect.SendsToken -> tokens[effect.token] = tokenReader.info(effect.token)
                is TxEffect.MovesTokenFrom -> tokens[effect.token] = tokenReader.info(effect.token)
                is TxEffect.GrantsAllowance -> {
                    tokens[effect.token] = tokenReader.info(effect.token)
                    contracts += effect.spender
                }
                is TxEffect.RevokesAllowance -> {
                    tokens[effect.token] = tokenReader.info(effect.token)
                    contracts += effect.spender
                }
                is TxEffect.GrantsAllItems -> contracts += listOf(effect.contract, effect.operator)
                is TxEffect.CallsUnknownFunction -> contracts += effect.contract
            }
        }
        val names = contracts.mapNotNull { address ->
            runCatching { explorer.contractName(address) }.getOrNull()?.let { address to it }
        }.toMap()
        val assets = tokens.keys.mapNotNull { token -> network.assetOf(token)?.let { token to it } }.toMap()
        // Removing a permission is always safe, so only tokens that leave the wallet (or may leave it) are checked.
        val risky = simulation.effects.mapNotNull { effect ->
            when (effect) {
                is TxEffect.SendsToken -> effect.token
                is TxEffect.MovesTokenFrom -> effect.token
                is TxEffect.GrantsAllowance -> effect.token
                else -> null
            }
        }.filter { it !in assets }.toSet()
        val risks = risky.mapNotNull { token ->
            runCatching { inspector.inspect(token, holder = quote.from) }.getOrNull()?.let { token to it }
        }.toMap()
        return TransactionPreview(simulation, quote.expectedFee, tokens, names, assets, risks, maxFee = quote.maxFee)
    }
}
