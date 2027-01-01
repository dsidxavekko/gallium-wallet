package app.gallium.wallet.feature.settings

import androidx.compose.material3.ButtonDefaults
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.ui.BadgeIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Everything the decoy screens can do, so the screen composables stay easy to preview and test. */
internal class DecoyActions(
    val onStart: () -> Unit = {},
    val onIntroContinue: () -> Unit = {},
    val onChangePin: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onRemoveConfirmed: () -> Unit = {},
    val onRemoveDismissed: () -> Unit = {},
    val onCopy: (EvmAddress) -> Unit = {},
    val onPhraseWrittenDown: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onDigit: (Char) -> Unit = {},
    val onBackspace: () -> Unit = {},
)

/** Settings → Security → "Decoy wallet". [onBack] closes the whole decoy flow. */
@Composable
fun DecoyRoute(onBack: () -> Unit, viewModel: DecoyViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val back = { if (!viewModel.onBack()) onBack() }
    BackHandler { back() }
    DecoyScreen(
        step = step,
        onBack = back,
        actions = DecoyActions(
            onStart = viewModel::onStart,
            onIntroContinue = viewModel::onIntroContinue,
            onChangePin = viewModel::onChangePin,
            onRemove = viewModel::onRemove,
            onRemoveConfirmed = viewModel::onRemoveConfirmed,
            onRemoveDismissed = viewModel::onRemoveDismissed,
            onCopy = { copyAddress(context, it) },
            onPhraseWrittenDown = viewModel::onPhraseWrittenDown,
            onDone = viewModel::onDone,
            onDigit = viewModel::onDigit,
            onBackspace = viewModel::onBackspace,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DecoyScreen(step: DecoyStep, onBack: () -> Unit, actions: DecoyActions) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (step is DecoyStep.Overview) Text(stringResource(R.string.decoy_title)) },
                navigationIcon = {
                    if (step != DecoyStep.Working && step !is DecoyStep.Done) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (step) {
                is DecoyStep.Overview -> Overview(step, actions)
                DecoyStep.Intro -> Intro(actions.onIntroContinue)
                is DecoyStep.CheckPin -> PinApproval(
                    title = stringResource(
                        if (step.kind == DecoyPinKind.Real) R.string.decoy_real_pin else R.string.decoy_old_pin,
                    ),
                    entered = step.entered,
                    length = PinRules.LENGTH,
                    wrongTriesLeft = step.wrongTriesLeft,
                    lockedOut = step.lockedOut,
                    onDigit = actions.onDigit,
                    onBackspace = actions.onBackspace,
                )
                is DecoyStep.NewPin -> SecureWindow {
                    NewPinPad(
                        title = stringResource(R.string.decoy_new_pin),
                        error = when {
                            step.weak -> stringResource(R.string.security_pin_weak)
                            step.mismatch -> stringResource(R.string.decoy_pin_mismatch)
                            step.taken -> stringResource(R.string.security_pin_taken)
                            else -> null
                        },
                        entered = step.entered,
                        onDigit = actions.onDigit,
                        onBackspace = actions.onBackspace,
                    )
                }
                is DecoyStep.ConfirmPin -> SecureWindow {
                    NewPinPad(stringResource(R.string.decoy_confirm_pin), null, step.entered, actions.onDigit, actions.onBackspace)
                }
                is DecoyStep.ShowPhrase -> SecureWindow { PhraseStep(step.words, actions.onPhraseWrittenDown) }
                is DecoyStep.Done -> Done(step.address, actions)
                DecoyStep.Working -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun Overview(step: DecoyStep.Overview, actions: DecoyActions) {
    if (step.confirmRemove) {
        AlertDialog(
            onDismissRequest = actions.onRemoveDismissed,
            title = { Text(stringResource(R.string.decoy_remove_title)) },
            text = { Text(stringResource(R.string.decoy_remove_text)) },
            confirmButton = {
                TextButton(
                    onClick = actions.onRemoveConfirmed,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.decoy_remove_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onRemoveDismissed) { Text(stringResource(R.string.decoy_remove_cancel)) }
            },
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        step.notice?.let { notice ->
            Text(
                stringResource(
                    when (notice) {
                        DecoyNotice.PinChanged -> R.string.decoy_notice_pin_changed
                        DecoyNotice.Removed -> R.string.decoy_notice_removed
                        DecoyNotice.Failed -> R.string.decoy_notice_failed
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = if (notice == DecoyNotice.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
        if (step.address == null) {
            if (step.setupAgain) {
                Text(
                    stringResource(R.string.decoy_setup_again),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
            Text(
                stringResource(R.string.decoy_intro_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            BigButton(stringResource(R.string.decoy_start), actions.onStart, Modifier.padding(top = 8.dp))
        } else {
            Text(
                stringResource(R.string.decoy_status_on),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            AddressTile(step.address, actions.onCopy)
            ListGroup {
                GroupedItem(
                    leading = { DecoyIcon(CoreUiR.drawable.ic_key) },
                    headline = { Text(stringResource(R.string.decoy_change_pin)) },
                    supporting = { Text(stringResource(R.string.decoy_change_pin_hint)) },
                    trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
                    onClick = actions.onChangePin,
                )
                GroupedItem(
                    leading = { DecoyIcon(CoreUiR.drawable.ic_warning) },
                    headline = { Text(stringResource(R.string.decoy_remove)) },
                    supporting = { Text(stringResource(R.string.decoy_remove_hint)) },
                    trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
                    onClick = actions.onRemove,
                )
            }
        }
    }
}

/** The decoy's address in groups of four, with a copy button: the person sends a little money here. */
@Composable
private fun AddressTile(address: EvmAddress, onCopy: (EvmAddress) -> Unit) {
    ListGroup {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.decoy_address),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(groupedAddress(address), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { onCopy(address) }) {
                    Icon(painterResource(CoreUiR.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.decoy_copy), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun Intro(onContinue: () -> Unit) = StepLayout(
    bottom = { BigButton(stringResource(R.string.decoy_start), onContinue) },
) {
    Text(stringResource(R.string.decoy_intro_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.decoy_intro_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ListGroup {
        for (text in listOf(
            R.string.decoy_intro_phrase,
            R.string.decoy_intro_money,
            R.string.decoy_intro_biometrics,
            R.string.decoy_intro_pins,
        )) {
            GroupedItem(headline = { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) })
        }
    }
}

/** The new phrase, shown once. No clipboard here: the phrase is written on paper. */
@Composable
private fun PhraseStep(words: List<String>, onDone: () -> Unit) = StepLayout(
    bottom = { BigButton(stringResource(R.string.decoy_phrase_done), onDone) },
) {
    Text(stringResource(R.string.decoy_phrase_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.decoy_phrase_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        words.chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { col, word ->
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                            Text(
                                "${row * 2 + col + 1}",
                                modifier = Modifier.width(28.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(word, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Done(address: EvmAddress, actions: DecoyActions) = StepLayout(
    centered = true,
    bottom = { BigButton(stringResource(R.string.decoy_done_button), actions.onDone) },
) {
    BadgeIcon(
        icon = CoreUiR.drawable.ic_check,
        container = GalliumTheme.colors.successContainer,
        content = GalliumTheme.colors.onSuccessContainer,
    )
    Text(stringResource(R.string.decoy_done_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.decoy_done_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AddressTile(address, actions.onCopy)
}

@Composable
private fun DecoyIcon(icon: Int) {
    Surface(
        modifier = Modifier.size(40.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

private fun copyAddress(context: Context, address: EvmAddress) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    // The address is public, like on the Receive screen. The label other apps can read is the same as there, too.
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.address_clip_label), address.checksummed))
}
