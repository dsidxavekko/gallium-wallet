package app.gallium.wallet.feature.receive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.amount.AmountDisplay
import app.gallium.wallet.core.ui.amount.AssetChoice
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.pin.NumberPad

/** "How much do you want to receive?": asset, amount and our own keypad, like the amount step of Send. */
@Composable
internal fun RequestAmountStep(
    entry: RequestEntry,
    onAsset: (Asset) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onShow: () -> Unit,
) {
    StepLayout(
        bottom = {
            NumberPad(onKey = onKey, onBackspace = onBackspace, decimalPoint = true, keyHeight = 56.dp)
            Spacer(Modifier.height(8.dp))
            BigButton(stringResource(R.string.receive_request_show), onShow, enabled = entry.amount() != null)
        },
    ) {
        Text(stringResource(R.string.receive_request_question), style = MaterialTheme.typography.headlineSmall)
        AssetChoice(Asset.entries, entry.asset, enabled = true, onAsset = onAsset)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = groupTileColor(),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
                AmountDisplay(entry.asset, entry.text)
            }
        }
        if (entry.asset == Asset.USYC) {
            Text(
                stringResource(R.string.receive_usyc_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
