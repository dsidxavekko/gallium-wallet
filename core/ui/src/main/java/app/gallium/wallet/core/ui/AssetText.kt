package app.gallium.wallet.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.gallium.wallet.core.chain.Asset

/** "US Dollar", "Euro", "US Yield Coin". */
@Composable
fun Asset.displayName(): String = stringResource(
    when (this) {
        Asset.USDC -> R.string.asset_usdc
        Asset.EURC -> R.string.asset_eurc
        Asset.USYC -> R.string.asset_usyc
    },
)
