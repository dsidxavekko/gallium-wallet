package app.gallium.wallet.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.TokenAmount

/**
 * A network fee before signing: what it will most likely be, and — when it can come out higher — the most the signed
 * transaction lets it be ("$0.02 (at most $0.05)"). When both round to the same text ("< $0.01") one is enough: that
 * text is true for the maximum too.
 */
@Composable
fun feeText(expected: TokenAmount, max: TokenAmount): String {
    val likely = DollarFormat.fee(expected)
    val most = DollarFormat.fee(max)
    return if (likely == most) likely else stringResource(R.string.fee_at_most, likely, most)
}
