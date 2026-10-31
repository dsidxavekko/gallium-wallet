package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import javax.inject.Inject

/**
 * A [Simulation] plus what's needed to say it in words: token symbols/decimals, contract names, and which
 * tokens are Circle's own [assets] (shown as "€25.00" rather than "25 EURC"; look-alike tokens never match).
 */
data class TransactionPreview(
    val simulation: Simulation,
    val fee: TokenAmount,
    val tokens: Map<EvmAddress, TokenInfo>,
    val names: Map<EvmAddress, String>,
    val assets: Map<EvmAddress, Asset> = emptyMap(),
)

class TransactionPreviewer @Inject constructor(
    private val network: ArcNetwork,
    private val simulator: TransactionSimulator,
    private val tokenReader: TokenReader,
    private val explorer: ExplorerApi,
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
        return TransactionPreview(simulation, quote.expectedFee, tokens, names, assets)
    }
}
