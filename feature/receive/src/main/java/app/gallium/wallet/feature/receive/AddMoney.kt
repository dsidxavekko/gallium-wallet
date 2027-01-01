package app.gallium.wallet.feature.receive

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress

/** Moves USDC from other networks to Arc through Circle; the person's other wallet signs there (`site/add-money.html`). */
private const val ADD_MONEY_PAGE = "https://dsidxavekko.github.io/gallium-wallet/add-money.html"

/** The page with [address] filled in. It goes after the `#`, which browsers don't send to the web server. */
internal fun addMoneyUrl(network: ArcNetwork, address: EvmAddress): String =
    "$ADD_MONEY_PAGE#to=${address.checksummed}" + if (network.isTestnet) "&net=testnet" else ""

/** Gallium itself stays on Arc only: it explains, and hands the link to wherever the other wallet is. */
@Composable
internal fun AddMoneyDialog(onOpen: () -> Unit, onCopy: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.receive_elsewhere)) },
        text = {
            Text(
                stringResource(R.string.receive_elsewhere_body),
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onCopy) { Text(stringResource(R.string.receive_copy_link)) } },
        dismissButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.receive_elsewhere_open)) } },
    )
}
