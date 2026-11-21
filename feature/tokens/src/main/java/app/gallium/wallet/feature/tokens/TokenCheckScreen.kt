package app.gallium.wallet.feature.tokens

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.ExplainLink
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.TokenReport
import app.gallium.wallet.core.scan.QrScanner
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.findingStyle
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.text
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.verdictStyle
import app.gallium.wallet.core.ui.verdictTitle

@Composable
fun TokenCheckRoute(onBack: () -> Unit, viewModel: TokenCheckViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hidden by viewModel.hidden.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = scanning || !viewModel.openedForToken && state !is TokenCheckState.Entry) {
        if (scanning) scanning = false else viewModel.back()
    }
    if (scanning) {
        QrScanner(onResult = { scanning = false; viewModel.onScanned(it) }, onCancel = { scanning = false })
        return
    }
    val context = LocalContext.current
    TokenCheckScreen(
        state = state,
        onBack = { if (!viewModel.back()) onBack() },
        onText = viewModel::onTextChanged,
        onPaste = { readClipboard(context)?.let(viewModel::onTextChanged) },
        onScan = { scanning = true },
        onSubmit = viewModel::submit,
        onRetry = viewModel::retry,
        onExplorer = { token -> openUrl(context, viewModel.explorerUrl(token)) },
        hidden = hidden,
        onToggleHidden = viewModel::toggleHidden,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TokenCheckScreen(
    state: TokenCheckState,
    onBack: () -> Unit,
    onText: (String) -> Unit = {},
    onPaste: () -> Unit = {},
    onScan: () -> Unit = {},
    onSubmit: () -> Unit = {},
    onRetry: () -> Unit = {},
    onExplorer: (app.gallium.wallet.core.crypto.EvmAddress) -> Unit = {},
    hidden: Boolean? = null,
    onToggleHidden: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(CoreUiR.string.token_check_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        StepTransition(state, key = { it::class }, motion = { _, _ -> StepMotion.Through }, modifier = Modifier.padding(padding)) { shown ->
            when (shown) {
                is TokenCheckState.Entry -> EntryStep(shown, onText, onPaste, onScan, onSubmit)
                is TokenCheckState.Checking -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.tokens_checking), style = MaterialTheme.typography.bodyLarge)
                }
                is TokenCheckState.Failed -> StepLayout(centered = true, bottom = { BigButton(stringResource(R.string.tokens_try_again), onClick = onRetry) }) {
                    Text(stringResource(R.string.tokens_failed), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
                is TokenCheckState.Done -> ReportStep(shown.report, onExplorer, hidden.takeIf { shown.report.official == null }, onToggleHidden)
            }
        }
    }
}

@Composable
private fun EntryStep(entry: TokenCheckState.Entry, onText: (String) -> Unit, onPaste: () -> Unit, onScan: () -> Unit, onSubmit: () -> Unit) {
    StepLayout(
        modifier = Modifier.imePadding(),
        bottom = { BigButton(stringResource(R.string.tokens_check), onClick = onSubmit, enabled = entry.text.isNotBlank()) },
    ) {
        Text(stringResource(R.string.tokens_entry_hint), style = MaterialTheme.typography.bodyLarge)
        ExplainLink(TermIds.TOKEN, Modifier.offset(x = (-12).dp))
        OutlinedTextField(
            value = entry.text,
            onValueChange = onText,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.tokens_address)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            isError = entry.problem != null,
            supportingText = entry.problem?.let { problem -> { Text(stringResource(problem.message())) } },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            minLines = 2,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconTonalButton(CoreUiR.drawable.ic_content_paste, stringResource(R.string.tokens_paste), onPaste, Modifier.weight(1f))
            IconTonalButton(CoreUiR.drawable.ic_qr_code_scanner, stringResource(R.string.tokens_scan), onScan, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ReportStep(
    report: TokenReport,
    onExplorer: (app.gallium.wallet.core.crypto.EvmAddress) -> Unit,
    hidden: Boolean?,
    onToggleHidden: () -> Unit,
) {
    val style = verdictStyle(report.verdict)
    val official = report.official != null
    StepLayout(
        bottom = {
            hidden?.let { now ->
                OutlinedButton(onClick = onToggleHidden, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Icon(
                        painterResource(if (now) CoreUiR.drawable.ic_visibility else CoreUiR.drawable.ic_visibility_off),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(if (now) R.string.tokens_show else R.string.tokens_hide))
                }
            }
            TextButton(onClick = { onExplorer(report.token) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tokens_view_explorer))
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ResultHeader(style.icon, style.container, style.content, verdictTitle(report))
            if (official) {
                Text(
                    stringResource(CoreUiR.string.token_official_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        ListGroup {
            GroupedItem(
                overline = { Text(stringResource(R.string.tokens_token)) },
                headline = { Text(listOfNotNull(report.name, report.symbol?.let { "($it)" }).joinToString(" ").ifEmpty { "?" }) },
                supporting = { Text(groupedAddress(report.token), fontFamily = FontFamily.Monospace) },
            )
        }
        SectionHeader(stringResource(R.string.tokens_found))
        val cascade = rememberCascade()
        ListGroup {
            if (report.findings.isEmpty()) {
                GroupedItem(
                    leading = { Icon(painterResource(CoreUiR.drawable.ic_check_circle), contentDescription = null, tint = GalliumTheme.colors.success) },
                    headline = { Text(stringResource(R.string.tokens_nothing_found)) },
                )
            }
            report.findings.forEachIndexed { index, finding ->
                val (icon, tint) = findingStyle(finding, official)
                GroupedItem(
                    modifier = Modifier.cascade(cascade, index),
                    leading = { Icon(painterResource(icon), contentDescription = null, tint = tint) },
                    headline = { Text(stringResource(finding.text()), style = MaterialTheme.typography.bodyLarge) },
                )
            }
        }
        Text(
            stringResource(CoreUiR.string.token_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun IconTonalButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier.height(48.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }
}

private fun EntryProblem.message(): Int = when (this) {
    EntryProblem.BadFormat -> R.string.tokens_bad_format
    EntryProblem.BadChecksum -> R.string.tokens_bad_checksum
    EntryProblem.NoAddressInCode -> R.string.tokens_no_address
}

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
