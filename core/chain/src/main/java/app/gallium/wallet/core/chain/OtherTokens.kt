package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/** Why a token is hidden from the asset list without being asked. */
enum class JunkReason {
    /** Calls itself USDC / EURC / USYC / "USD Coin" but isn't Circle's contract. */
    ImitatesCircle,

    /** A link or a "claim your reward" in its name or symbol. */
    ScamName,

    /** The explorer marked it as a scam. */
    FlaggedByExplorer,

    /** A tiny amount nobody asked for: the usual way scam tokens land in wallets. */
    Dust,

    /** It doesn't say how many decimals it has, so no amount can be shown honestly. */
    NoDecimals,
}

/** A token the wallet holds that isn't one of Circle's [Asset]s. [junk] is non-null when it should be hidden by default. */
data class OtherToken(
    val token: EvmAddress,
    val name: String?,
    val symbol: String?,
    val amount: TokenAmount?,
    val junk: JunkReason?,
)

object OtherTokens {

    /**
     * Every held token except Circle's own (shown as [Asset]s) and empty balances, each judged for junk.
     * Only cheap signals are used here (name, explorer mark, amount); the full [TokenInspector] check runs when
     * someone opens the token.
     */
    fun from(balances: List<ExplorerTokenBalance>, network: ArcNetwork): List<OtherToken> =
        balances
            .filter { it.units.signum() > 0 && it.units.bitLength() <= 256 && network.assetOf(it.token) == null }
            .distinctBy { it.token }
            .map { b ->
                val name = b.name?.let(::clean)
                val symbol = b.symbol?.let(::clean)?.take(MAX_SYMBOL_LENGTH)
                OtherToken(b.token, name, symbol, b.decimals?.let { TokenAmount(b.units, it) }, junkReason(b, name, symbol))
            }

    fun junkReason(b: ExplorerTokenBalance, name: String? = b.name, symbol: String? = b.symbol): JunkReason? = when {
        TokenRisk.imitatesCircle(name, symbol) -> JunkReason.ImitatesCircle
        TokenRisk.isScamName(name) || TokenRisk.isScamName(symbol) -> JunkReason.ScamName
        b.flaggedAsScam -> JunkReason.FlaggedByExplorer
        b.decimals == null -> JunkReason.NoDecimals
        isDust(b.units, b.decimals) -> JunkReason.Dust
        else -> null
    }

    /** Less than 0.0001 of a whole token. Without prices on Arc this is a count, not a dollar value. */
    fun isDust(units: BigInteger, decimals: Int): Boolean =
        decimals >= DUST_DECIMALS && units < BigInteger.TEN.pow(decimals - DUST_DECIMALS)

    /**
     * Shown in the list or tucked under "Hidden": the user's choice wins, otherwise junk is hidden.
     * [hidden] / [shown] are the tokens the user hid or brought back by hand.
     */
    fun isHidden(token: OtherToken, hidden: Set<EvmAddress>, shown: Set<EvmAddress>): Boolean = when (token.token) {
        in hidden -> true
        in shown -> false
        else -> token.junk != null
    }

    /** "1,234.5678 MOON" (at most 4 decimals, cut off), "< 0.0001 MOON" for dust, or null without decimals. */
    fun balanceText(token: OtherToken): String? {
        val amount = token.amount ?: return null
        val suffix = token.symbol?.let { " $it" }.orEmpty()
        if (isDust(amount.units, amount.decimals)) return "\u200E< 0.0001$suffix" // the mark: see DollarFormat.fee
        return MoneyText.format(MoneyText.exact(amount.toBigDecimal(), SHOWN_DECIMALS), suffix = suffix, maxDecimals = SHOWN_DECIMALS)
    }

    private fun clean(text: String): String? = ForeignText.cleanKeepingLinks(text, MAX_NAME_LENGTH)

    private const val DUST_DECIMALS = 4
    private const val SHOWN_DECIMALS = 4
    private const val MAX_NAME_LENGTH = 40
    private const val MAX_SYMBOL_LENGTH = 12
}
