package app.gallium.wallet.feature.receive

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.app.Activity
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.ExplainLink
import app.gallium.wallet.core.ui.NetworkLabel
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.nfc.NfcAvailability
import app.gallium.wallet.core.nfc.NfcPayload
import app.gallium.wallet.core.nfc.NfcState
import app.gallium.wallet.core.ui.qr.QrCode
import app.gallium.wallet.core.ui.qr.QrMatrix
import androidx.compose.ui.draw.clip
import app.gallium.wallet.core.ui.theme.GalliumTheme
import kotlinx.coroutines.launch
import app.gallium.wallet.core.ui.R as CoreUiR

@Composable
fun ReceiveScreen(onBack: () -> Unit, onSplit: () -> Unit, viewModel: ReceiveViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedText = stringResource(R.string.receive_copied)
    val linkCopiedText = stringResource(R.string.receive_link_copied)
    val clipLabel = stringResource(R.string.receive_clip_label)
    val linkClipLabel = stringResource(R.string.receive_request_clip_label)
    val requestMessage = { request: PaymentRequestState, address: EvmAddress ->
        resources.getString(R.string.receive_share_request, request.label, state.networkName, address.checksummed, request.uri)
    }

    // Back from the amount step returns to the address, not out of the screen. Back from "hold phones together" too.
    BackHandler(enabled = state.entry != null || state.tap) { if (state.tap) viewModel.stopTap() else viewModel.cancelEntry() }

    // NFC can be switched on or off while the screen is open, so it is read again every time the person comes back.
    var nfc by remember { mutableStateOf(NfcAvailability.state(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { nfc = NfcAvailability.state(context) }
    val activity = context.findActivity()
    NfcTagEffect(
        link = state.tapLink.takeIf { state.tap && nfc == NfcState.READY },
        // Read at that moment: the wallet may have locked and ended the step while the app was away.
        current = {
            val now = viewModel.state.value
            now.tapLink.takeIf { now.tap && NfcAvailability.state(context) == NfcState.READY }
        },
        onOffered = { activity?.let(NfcAvailability::prefer) },
        onWithdrawn = { activity?.let(NfcAvailability::release) },
    )

    val uriHandler = LocalUriHandler.current
    var addMoney by rememberSaveable { mutableStateOf(false) }
    val addMoneyLink = state.addMoneyLink
    if (addMoney && addMoneyLink != null) {
        AddMoneyDialog(
            onOpen = {
                addMoney = false
                // No browser on the phone: nothing to open.
                runCatching { uriHandler.openUri(addMoneyLink) }
            },
            onCopy = {
                addMoney = false
                copyText(context, linkClipLabel, addMoneyLink)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(linkCopiedText) }
            },
            onDismiss = { addMoney = false },
        )
    }

    ReceiveContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onCopy = { address ->
            copyText(context, clipLabel, address.checksummed)
            // Android 13+ shows its own "copied" confirmation.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(copiedText) }
        },
        onShare = { address -> shareText(context, address.checksummed) },
        onStartRequest = viewModel::startRequest,
        onCancelEntry = viewModel::cancelEntry,
        onAsset = viewModel::onAsset,
        onKey = viewModel::onKey,
        onBackspace = viewModel::onBackspace,
        onShowRequest = viewModel::confirmRequest,
        onCopyLink = { request ->
            copyText(context, linkClipLabel, request.uri)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(linkCopiedText) }
        },
        onShareLink = { request -> state.address?.let { shareText(context, requestMessage(request, it)) } },
        onClearRequest = viewModel::clearRequest,
        onSplit = onSplit,
        onAddMoney = { addMoney = true },
        nfc = nfc,
        onStartTap = viewModel::startTap,
        onStopTap = viewModel::stopTap,
        onOpenNfcSettings = { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
    )
}

/**
 * Offers [link] as an NFC tag while it is there, and never while the app is out of sight: nothing is recomposed then,
 * so the tag is taken back on stop directly, and [current] says what to offer again on the way back.
 */
@Composable
internal fun NfcTagEffect(link: String?, current: () -> String?, onOffered: () -> Unit = {}, onWithdrawn: () -> Unit = {}) {
    fun offer(uri: String) {
        if (NfcPayload.offer(uri)) onOffered()
    }

    fun withdraw() {
        NfcPayload.withdraw()
        onWithdrawn()
    }
    DisposableEffect(link) {
        link?.let(::offer)
        onDispose { withdraw() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { withdraw() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { current()?.let(::offer) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiveContent(
    state: ReceiveUiState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onCopy: (EvmAddress) -> Unit,
    onShare: (EvmAddress) -> Unit,
    onStartRequest: () -> Unit = {},
    onCancelEntry: () -> Unit = {},
    onAsset: (Asset) -> Unit = {},
    onKey: (Char) -> Unit = {},
    onBackspace: () -> Unit = {},
    onShowRequest: () -> Unit = {},
    onCopyLink: (PaymentRequestState) -> Unit = {},
    onShareLink: (PaymentRequestState) -> Unit = {},
    onClearRequest: () -> Unit = {},
    onSplit: () -> Unit = {},
    onAddMoney: () -> Unit = {},
    nfc: NfcState = NfcState.UNSUPPORTED,
    onStartTap: () -> Unit = {},
    onStopTap: () -> Unit = {},
    onOpenNfcSettings: () -> Unit = {},
) {
    val entry = state.entry
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (entry != null) R.string.receive_request else R.string.receive_title)) },
                navigationIcon = {
                    IconButton(onClick = if (state.tap) onStopTap else if (entry != null) onCancelEntry else onBack) {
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
        if (entry != null) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                RequestAmountStep(entry, onAsset, onKey, onBackspace, onShowRequest)
            }
            return@Scaffold
        }
        if (state.tap) {
            TapStep(state, nfc, padding, onStopTap, onOpenNfcSettings)
            return@Scaffold
        }
        val request = state.request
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
            if (request != null) {
                Text(
                    stringResource(R.string.receive_requesting, request.label),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                )
            }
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
                    QrCode(
                        qr = request?.qr ?: qr,
                        description = stringResource(
                            if (request != null) R.string.receive_request_qr_description else R.string.receive_qr_description,
                        ),
                        modifier = Modifier.widthIn(max = 260.dp).fillMaxWidth(),
                    )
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
            ExplainLink(TermIds.ADDRESS)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (request != null) {
                    Button(onClick = { onCopyLink(request) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                        ButtonLabel(CoreUiR.drawable.ic_content_copy, stringResource(R.string.receive_copy_link))
                    }
                    OutlinedButton(onClick = { onShareLink(request) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                        ButtonLabel(CoreUiR.drawable.ic_share, stringResource(R.string.receive_share))
                    }
                } else {
                    Button(onClick = { onCopy(address) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                        ButtonLabel(CoreUiR.drawable.ic_content_copy, stringResource(R.string.receive_copy))
                    }
                    OutlinedButton(onClick = { onShare(address) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                        ButtonLabel(CoreUiR.drawable.ic_share, stringResource(R.string.receive_share))
                    }
                }
            }
            if (request != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onStartRequest, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.receive_change_amount))
                    }
                    TextButton(onClick = onClearRequest, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.receive_clear_amount))
                    }
                }
            } else {
                FilledTonalButton(onClick = onStartRequest, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.receive_request), style = MaterialTheme.typography.titleMedium)
                }
                if (nfc != NfcState.UNSUPPORTED) OutlinedButton(onClick = onStartTap, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    ButtonLabel(CoreUiR.drawable.ic_nfc, stringResource(R.string.receive_tap))
                }
                // A bill shared with friends is several requests at once: it has its own screen.
                if (!state.simple) OutlinedButton(onClick = onSplit, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.receive_split), style = MaterialTheme.typography.titleMedium)
                }
                if (!state.simple) TextButton(onClick = onAddMoney, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.receive_elsewhere), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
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

/** "Hold phones together": while this is open the phone shows the payment link to a phone held against it. */
@Composable
private fun TapStep(
    state: ReceiveUiState,
    nfc: NfcState,
    padding: androidx.compose.foundation.layout.PaddingValues,
    onDone: () -> Unit,
    onOpenNfcSettings: () -> Unit,
) {
    val request = state.request
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        NetworkLabel(stringResource(R.string.receive_network, state.networkName))
        Icon(
            painterResource(CoreUiR.drawable.ic_nfc),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(96.dp),
        )
        if (nfc == NfcState.OFF) {
            Text(stringResource(R.string.receive_tap_off_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.receive_tap_off_body),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onOpenNfcSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.receive_tap_off_button), style = MaterialTheme.typography.titleMedium)
            }
        } else {
            Text(stringResource(R.string.receive_tap_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                if (request != null) stringResource(R.string.receive_tap_body_amount, request.label) else stringResource(R.string.receive_tap_body_plain),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.receive_tap_note),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalButton(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.receive_tap_done), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ButtonLabel(@DrawableRes icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

private fun copyText(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    // Addresses and payment links are public, so they are not marked sensitive: the system preview lets the user check what was copied.
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(ClipDescription.MIMETYPE_TEXT_PLAIN)
        .putExtra(Intent.EXTRA_TEXT, text)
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
