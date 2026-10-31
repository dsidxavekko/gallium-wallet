package app.gallium.wallet.feature.receive

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.NetworkLabel
import app.gallium.wallet.core.ui.groupTileColor
import androidx.compose.ui.draw.clip
import app.gallium.wallet.core.ui.theme.GalliumTheme
import kotlinx.coroutines.launch
import app.gallium.wallet.core.ui.R as CoreUiR

@Composable
fun ReceiveScreen(onBack: () -> Unit, viewModel: ReceiveViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedText = stringResource(R.string.receive_copied)
    val clipLabel = stringResource(R.string.receive_clip_label)

    ReceiveContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onCopy = { address ->
            copyAddress(context, clipLabel, address)
            // Android 13+ shows its own "copied" confirmation.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(copiedText) }
        },
        onShare = { address -> shareAddress(context, address) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiveContent(
    state: ReceiveUiState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onCopy: (EvmAddress) -> Unit,
    onShare: (EvmAddress) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.receive_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(CoreUiR.drawable.ic_arrow_back),
                            contentDescription = stringResource(CoreUiR.string.navigate_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val address = state.address
        val qr = state.qr
        if (address == null || qr == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NetworkLabel(stringResource(R.string.receive_network, state.networkName))
            // QR and address on one card: they are the same thing in two forms. Tapping the address copies it.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = groupTileColor(),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    QrCode(qr, Modifier.widthIn(max = 260.dp).fillMaxWidth())
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(onClickLabel = stringResource(R.string.receive_copy)) { onCopy(address) }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(R.string.receive_address_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            address.grouped(),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onCopy(address) }, modifier = Modifier.weight(1f).height(56.dp)) {
                    ButtonLabel(CoreUiR.drawable.ic_content_copy, stringResource(R.string.receive_copy))
                }
                OutlinedButton(onClick = { onShare(address) }, modifier = Modifier.weight(1f).height(56.dp)) {
                    ButtonLabel(CoreUiR.drawable.ic_share, stringResource(R.string.receive_share))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    painterResource(CoreUiR.drawable.ic_info),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(R.string.receive_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ButtonLabel(@DrawableRes icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** Always black on white, also in dark theme: many scanners can't read inverted codes. */
@Composable
private fun QrCode(qr: QrMatrix, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.receive_qr_description)
    Surface(
        modifier = modifier.aspectRatio(1f).semantics { contentDescription = description },
        shape = MaterialTheme.shapes.large,
        color = Color.White,
    ) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val cell = size.minDimension / qr.size
            // Whole cells overlap by a hair so no seams show between neighbouring dark modules.
            val cellSize = Size(cell + 0.5f, cell + 0.5f)
            for (y in 0 until qr.size) {
                for (x in 0 until qr.size) {
                    if (qr.isDark(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), cellSize)
                }
            }
        }
    }
}

private fun copyAddress(context: Context, label: String, address: EvmAddress) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    // The address is public, so it is not marked sensitive: the system preview lets the user check what was copied.
    clipboard.setPrimaryClip(ClipData.newPlainText(label, address.checksummed))
}

private fun shareAddress(context: Context, address: EvmAddress) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(ClipDescription.MIMETYPE_TEXT_PLAIN)
        .putExtra(Intent.EXTRA_TEXT, address.checksummed)
    context.startActivity(Intent.createChooser(send, null))
}

@Preview(showBackground = true)
@Composable
private fun ReceivePreview() {
    val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    GalliumTheme {
        ReceiveContent(
            state = ReceiveUiState("Arc Testnet", address, QrMatrix.encode(address.checksummed)),
            snackbar = SnackbarHostState(),
            onBack = {},
            onCopy = {},
            onShare = {},
        )
    }
}
