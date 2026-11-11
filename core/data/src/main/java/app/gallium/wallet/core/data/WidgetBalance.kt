package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.FiatFormat
import app.gallium.wallet.core.chain.PortfolioValue
import app.gallium.wallet.core.chain.TokenAmount
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The one number on the home-screen widget: the same total as on Home, in the currency chosen in Settings.
 * It needs only the wallet's public address, never the recovery phrase or a PIN.
 */
class WidgetBalance @Inject constructor(
    private val seedVault: SeedVault,
    private val balances: AssetBalances,
    private val rates: ExchangeRates,
    private val settings: AppSettings,
) {
    /** "$1,563.80", or null when there is no wallet yet. Throws `ChainException` when the network can't be reached. */
    suspend fun load(): String? {
        val owner = withContext(Dispatchers.IO) { seedVault.address() } ?: return null
        val currency = settings.totalCurrency.first()
        val all = balances.of(owner)
        // The euro rate is only asked for when the total needs it: no third-party request for everyone else.
        val eurUsd = if (PortfolioValue.needsRate(all, currency)) rates.eurUsd() else null
        return text(all, eurUsd, currency)
    }

    companion object {
        /**
         * The total in [currency]. Without a rate for money held in the other currency, the certain part is shown
         * in its own money instead of a guess: the chosen currency's own token if there is any, otherwise the dollars.
         * USYC is never counted (it has no price on Arc), as on Home.
         */
        fun text(all: Map<Asset, TokenAmount>, eurUsd: BigDecimal?, currency: Fiat): String {
            if (eurUsd == null && PortfolioValue.needsRate(all, currency)) {
                val shown = if (all[currency.native]?.isZero == false) currency else Fiat.USD
                return AssetFormat.balance(shown.native, all[shown.native] ?: shown.native.zero())
            }
            return FiatFormat.balance(currency, PortfolioValue.total(all, eurUsd, currency).value)
        }
    }
}
