package app.gallium.wallet.core.ui.amount

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.ui.R

/**
 * The amount as big centred digits with the currency sign, like a price tag; typed on the `NumberPad`
 * below with [AmountKeys]. [isError] paints it in the error colour.
 */
@Composable
fun AmountDisplay(asset: Asset, text: String, isError: Boolean = false) {
    val prefix = AssetFormat.prefix(asset)
    val label = stringResource(
        when (asset) {
            Asset.USDC -> R.string.amount_label_usdc
            Asset.EURC -> R.string.amount_label_eurc
            Asset.USYC -> R.string.amount_label_usyc
        },
    )
    val color = when {
        isError -> MaterialTheme.colorScheme.error
        text.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val style = MaterialTheme.typography.displayMedium
    val number = (prefix.orEmpty()) + text.ifEmpty { "0" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "$label: ${text.ifEmpty { "0" }}" },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A long amount shrinks instead of wrapping.
        Text(
            number,
            style = style,
            color = color,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = style.fontSize),
            modifier = Modifier.weight(1f, fill = false),
        )
        if (prefix == null) {
            Spacer(Modifier.width(8.dp))
            Text(asset.symbol, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** USDC / EURC / USYC as one segmented control. */
@Composable
fun AssetChoice(choices: List<Asset>, selected: Asset, enabled: Boolean, onAsset: (Asset) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        choices.forEachIndexed { index, asset ->
            SegmentedButton(
                selected = asset == selected,
                onClick = { onAsset(asset) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                icon = {},
            ) {
                Text(asset.symbol)
            }
        }
    }
}
