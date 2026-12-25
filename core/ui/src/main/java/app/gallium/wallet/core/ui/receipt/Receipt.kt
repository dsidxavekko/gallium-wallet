package app.gallium.wallet.core.ui.receipt

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.R
import app.gallium.wallet.core.ui.fullDate
import app.gallium.wallet.core.ui.groupedAddress
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What a receipt says about one payment: only what the blockchain shows to anyone, plus [name] if the person wants it.
 * The other side's address is [person]; the wallet's own address and a payment note never appear.
 */
data class Receipt(
    val asset: Asset,
    val amount: TokenAmount,
    /** True for money sent, false for money received. */
    val sent: Boolean,
    val person: EvmAddress,
    /** The contact's name, which is the person's own word: shown only when they switch it on. */
    val name: String?,
    /** Unix seconds. */
    val timestamp: Long,
    val network: String,
    val explorerUrl: String,
)

/** The receipt as it will look, a switch for the name, and "Share". */
@Composable
fun ReceiptDialog(receipt: Receipt, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picture = rememberGraphicsLayer()
    var withName by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.receipt_share)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReceiptCard(
                    receipt,
                    withName,
                    Modifier.drawWithContent {
                        picture.record { this@drawWithContent.drawContent() }
                        drawLayer(picture)
                    },
                )
                if (receipt.name != null) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(withName, role = Role.Switch, onValueChange = { withName = it }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.receipt_show_name), Modifier.weight(1f))
                        Switch(checked = withName, onCheckedChange = null)
                    }
                }
                Text(stringResource(R.string.receipt_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        val bitmap = picture.toImageBitmap().asAndroidBitmap()
                        val png = withContext(Dispatchers.Default) { bitmap.toPng() }
                        share(context, png, receipt.explorerUrl)
                        onDismiss()
                    }
                },
            ) { Text(stringResource(R.string.receipt_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.receipt_cancel)) } },
    )
}

/** The picture itself. Opaque, so it reads the same on any background. */
@Composable
fun ReceiptCard(receipt: Receipt, withName: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(if (receipt.sent) R.string.receipt_sent else R.string.receipt_received),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(AssetFormat.exact(receipt.asset, receipt.amount), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        Line(stringResource(if (receipt.sent) R.string.receipt_to else R.string.receipt_from)) {
            receipt.name?.takeIf { withName }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            Text(groupedAddress(receipt.person), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        }
        Line(stringResource(R.string.receipt_date)) { Text(fullDate(receipt.timestamp), style = MaterialTheme.typography.bodyLarge) }
        // On test networks the money is not real, and the receipt says which network it was.
        Line(stringResource(R.string.receipt_network)) { Text(receipt.network, style = MaterialTheme.typography.bodyLarge) }
        Text("Gallium Wallet", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Line(label: String, value: @Composable () -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

private fun Bitmap.toPng(): ByteArray {
    // A layer is drawn into graphics memory, which can't be compressed directly.
    val readable = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
    return ByteArrayOutputStream().also { readable.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

private fun share(context: Context, png: ByteArray, link: String) {
    val uri = ReceiptProvider.hold(context, png)
    val send = Intent(Intent.ACTION_SEND)
        .setType(ReceiptProvider.MIME)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, link)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        // No app takes a picture: nothing to do.
    }
}
