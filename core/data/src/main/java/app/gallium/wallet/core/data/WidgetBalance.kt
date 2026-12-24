package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FiatFormat
import app.gallium.wallet.core.chain.PortfolioValue
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one number on the home-screen widget: the same dollar total as the big number on Home.
 * It needs only the wallet's public address, never the recovery phrase or a PIN.
 */
class WidgetBalance @Inject constructor(
    private val seedVault: SeedVault,
    private val balances: AssetBalances,
    private val rates: ExchangeRates,
    private val active: ActiveProfile,
) {
    /** "$1,563.80", or null when there is no wallet yet. Throws `ChainException` when the network can't be reached. */
    suspend fun load(): String? {
        val owner = withContext(Dispatchers.IO) { realOwner(active, seedVault::address) } ?: return null
        val all = balances.of(owner)
        // The euro rate is only asked for when the total needs it: no third-party request for everyone else.
        val eurUsd = if (PortfolioValue.needsRate(all, Fiat.USD)) rates.eurUsd() else null
        return text(all, eurUsd, Fiat.USD)
    }

    companion object {
        /**
         * [address] only if it is the real wallet's. The vault answers for whichever wallet is open, and the decoy may be
         * opened at any moment, so the profile is checked on both sides of the read.
         */
        internal fun realOwner(active: ActiveProfile, address: () -> EvmAddress?): EvmAddress? {
            if (active.isDecoy) return null
            return address().takeUnless { active.isDecoy }
        }

        /**
         * The total in [currency]. Without a rate for money held in the other currency, the certain part is shown
         * in its own money instead of a guess: the chosen currency's own token if there is any, otherwise the dollars.
         * USYC is never counted (it has no price on Arc), as on Home.
         */
        fun text(all: Map<Asset, TokenAmount>, eurUsd: BigDecimal?, currency: Fiat, perUsd: BigDecimal? = null): String {
            if (!PortfolioValue.ratesKnown(all, eurUsd, currency, perUsd)) {
                val shown = currency.native?.takeIf { all[it]?.isZero == false } ?: Asset.USDC
                return AssetFormat.balance(shown, all[shown] ?: shown.zero())
            }
            return FiatFormat.balance(currency, PortfolioValue.total(all, eurUsd, currency, perUsd).value)
        }
    }
}
