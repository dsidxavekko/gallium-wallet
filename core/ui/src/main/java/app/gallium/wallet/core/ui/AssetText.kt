package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

/** A round badge with the currency sign ($, €, Y): tells assets apart at a glance, without brand logos. */
@Composable
fun AssetIcon(asset: Asset, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (asset) {
        Asset.USDC -> scheme.primaryContainer to scheme.onPrimaryContainer
        Asset.EURC -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        Asset.USYC -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    LetterBadge(
        text = when (asset) {
            Asset.USDC -> "$"
            Asset.EURC -> "€"
            Asset.USYC -> "Y"
        },
        container = container,
        content = content,
        modifier = modifier,
    )
}

/** A 40dp circle with one or two characters on it. */
@Composable
fun LetterBadge(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.size(40.dp), shape = CircleShape, color = container, contentColor = content) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}
