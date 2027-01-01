package app.gallium.wallet.feature.onboarding

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.ui.BadgeIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ExplainLink
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.pin.PinDots
import app.gallium.wallet.core.ui.pin.PinPad
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.rememberGoogleDriveAccess
import app.gallium.wallet.core.ui.theme.GalliumTheme

@Composable
fun OnboardingScreen(
    onWalletReady: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val phraseLost by viewModel.phraseLost.collectAsStateWithLifecycle()
    if (phraseLost) {
        AlertDialog(
            onDismissRequest = viewModel::onPhraseLostSeen,
            title = { Text(stringResource(R.string.onboarding_phrase_lost_title)) },
            text = { Text(stringResource(R.string.onboarding_phrase_lost_body)) },
            confirmButton = {
                TextButton(onClick = viewModel::onPhraseLostSeen) { Text(stringResource(R.string.onboarding_phrase_lost_ok)) }
            },
        )
    }
    val askReplace by viewModel.askReplace.collectAsStateWithLifecycle()
    if (askReplace) {
        AlertDialog(
            onDismissRequest = { viewModel.onReplaceAnswer(agreed = false) },
            title = { Text(stringResource(R.string.onboarding_replace_title)) },
            text = { Text(stringResource(R.string.onboarding_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.onReplaceAnswer(agreed = true) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.onboarding_replace_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.onReplaceAnswer(agreed = false) }) { Text(stringResource(R.string.onboarding_replace_cancel)) }
            },
        )
    }
    val google = rememberGoogleDriveAccess(onToken = viewModel::onGoogleToken, onFailed = viewModel::onGoogleFailed)
    LaunchedEffect(step) {
        if (viewModel.takeGoogleRequest()) google.request()
    }

    BackHandler(enabled = step != OnboardingStep.Welcome && step !is OnboardingStep.OldWallet && step !is OnboardingStep.Done) {
        viewModel.onBack()
    }

    Surface(Modifier.fillMaxSize()) {
        StepTransition(step, key = ::stepKey, motion = ::stepMotion) { current ->
            when (val s = current) {
                OnboardingStep.Welcome -> WelcomeStep(
                    onCreate = viewModel::onCreateWallet,
                    onImport = viewModel::onImportWallet,
                    onRestore = viewModel::onRestoreFromDrive,
                )
                is OnboardingStep.OldWallet -> OldWalletStep(
                    address = s.address,
                    onImport = viewModel::onImportWallet,
                    onRestore = viewModel::onRestoreFromDrive,
                    onCreate = viewModel::onCreateWallet,
                )
                OnboardingStep.RestoreIntro -> RestoreIntroStep(onContinue = viewModel::onRestoreContinue)
                // The reply is lost if the screen went away while Google was deciding: the person can ask again.
                OnboardingStep.RestoreConnecting ->
                    RestoreWaitingStep(R.string.onboarding_restore_connecting, onRetry = google::request)
                is OnboardingStep.RestorePassword -> SecureWindow {
                    RestorePasswordStep(wrong = s.wrong, onSubmit = viewModel::onRestorePassword)
                }
                OnboardingStep.Restoring -> RestoreWaitingStep(R.string.onboarding_restore_working)
                is OnboardingStep.RestoreFailed -> RestoreFailedStep(
                    reason = s.reason,
                    onBack = { viewModel.onBack() },
                )
                OnboardingStep.Warning -> WarningStep(onAccept = viewModel::onWarningAccepted)
                is OnboardingStep.ShowPhrase -> SecureWindow {
                    PhraseStep(words = s.words, retry = s.retry, onDone = viewModel::onPhraseWrittenDown)
                }
                is OnboardingStep.Verify -> SecureWindow {
                    VerifyStep(step = s, onAnswer = viewModel::onAnswer)
                }
                is OnboardingStep.Import -> SecureWindow {
                    ImportStep(
                        step = s,
                        actions = ImportActions(
                            onKey = viewModel::onKey,
                            onBackspace = viewModel::onBackspace,
                            onNext = viewModel::onNextWord,
                            onSuggestion = viewModel::onSuggestion,
                            onSlot = viewModel::onSlotSelected,
                            onWordCount = viewModel::onWordCount,
                            onPaste = viewModel::onPaste,
                            onContinue = viewModel::onImportContinue,
                        ),
                    )
                }
                is OnboardingStep.ConfirmImport -> SecureWindow {
                    ConfirmImportStep(
                        address = s.address,
                        onImport = viewModel::onImportConfirmed,
                        onEdit = { viewModel.onBack() },
                    )
                }
                is OnboardingStep.CreatePin -> SecureWindow {
                    PinStep(
                        title = stringResource(R.string.onboarding_pin_create_title),
                        body = stringResource(R.string.onboarding_pin_create_body),
                        entered = s.entered,
                        error = when (s.error) {
                            PinError.Weak -> stringResource(R.string.onboarding_pin_weak)
                            PinError.Mismatch -> stringResource(R.string.onboarding_pin_mismatch)
                            null -> null
                        },
                        onDigit = viewModel::onPinDigit,
                        onBackspace = viewModel::onPinBackspace,
                    )
                }
                is OnboardingStep.ConfirmPin -> SecureWindow {
                    PinStep(
                        title = stringResource(R.string.onboarding_pin_confirm_title),
                        body = null,
                        entered = s.entered,
                        error = null,
                        onDigit = viewModel::onPinDigit,
                        onBackspace = viewModel::onPinBackspace,
                    )
                }
                OnboardingStep.Saving -> SavingStep()
                is OnboardingStep.EnableBiometrics -> {
                    val authenticator = rememberBiometricAuthenticator(
                        title = stringResource(R.string.onboarding_biometrics_prompt_title),
                        cancelLabel = stringResource(R.string.onboarding_biometrics_prompt_cancel),
                    )
                    BiometricsStep(
                        busy = s.busy,
                        onEnable = {
                            viewModel.biometricCipher()?.let { cipher ->
                                authenticator.authenticate(cipher, viewModel::onBiometricAuthenticated, onCancel = {}, onUsePin = null)
                            }
                        },
                        onSkip = viewModel::onSkipBiometrics,
                    )
                }
                is OnboardingStep.Done -> DoneStep(imported = s.imported, onContinue = onWalletReady)
                OnboardingStep.Error -> ErrorStep(onRetry = { viewModel.onBack() })
            }
        }
    }
}

/** Each quiz question is its own screen; other steps re-render in place as they change. */
private fun stepKey(step: OnboardingStep): Any = if (step is OnboardingStep.Verify) "verify-${step.number}" else step::class

private fun stepMotion(from: OnboardingStep, to: OnboardingStep): StepMotion = when {
    from == OnboardingStep.Saving || to == OnboardingStep.Saving || to is OnboardingStep.Done || to == OnboardingStep.Error ->
        StepMotion.Through
    stepOrder(to) >= stepOrder(from) -> StepMotion.Forward
    else -> StepMotion.Back
}

private fun stepOrder(step: OnboardingStep): Int = when (step) {
    OnboardingStep.Welcome, is OnboardingStep.OldWallet -> 0
    OnboardingStep.Warning, OnboardingStep.RestoreIntro -> 1
    is OnboardingStep.ShowPhrase, is OnboardingStep.Import, OnboardingStep.RestoreConnecting,
    is OnboardingStep.RestorePassword, OnboardingStep.Restoring, is OnboardingStep.RestoreFailed -> 2
    is OnboardingStep.Verify, is OnboardingStep.ConfirmImport -> 3
    is OnboardingStep.CreatePin -> 4
    is OnboardingStep.ConfirmPin -> 5
    OnboardingStep.Saving -> 6
    is OnboardingStep.EnableBiometrics -> 7
    is OnboardingStep.Done -> 8
    OnboardingStep.Error -> 9
}

@Composable
private fun StepLayout(
    title: String,
    body: String? = null,
    header: (@Composable () -> Unit)? = null,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
    ) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(32.dp))
            header?.invoke()
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (body != null) {
                Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) = BigButton(text, onClick)

@Composable
internal fun WelcomeStep(onCreate: () -> Unit, onImport: () -> Unit, onRestore: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_welcome_title),
    body = stringResource(R.string.onboarding_welcome_body),
    header = {
        BadgeIcon(
            CoreUiR.drawable.ic_logo,
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    },
    bottom = {
        PrimaryButton(stringResource(R.string.onboarding_create_wallet), onCreate)
        OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.onboarding_import_wallet), style = MaterialTheme.typography.titleMedium)
        }
        TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.onboarding_restore_drive))
        }
    },
) {
    Spacer(Modifier.height(8.dp))
    val cascade = rememberCascade()
    ListGroup {
        PointTile(CoreUiR.drawable.ic_attach_money, R.string.onboarding_welcome_point_dollars, Modifier.cascade(cascade, 0))
        PointTile(CoreUiR.drawable.ic_bolt, R.string.onboarding_welcome_point_fast, Modifier.cascade(cascade, 1))
        PointTile(CoreUiR.drawable.ic_lock, R.string.onboarding_welcome_point_keys, Modifier.cascade(cascade, 2))
    }
}

/** The wallet an earlier version left here needs its phrase; [address] tells the person which wallet it is. */
@Composable
internal fun OldWalletStep(address: EvmAddress?, onImport: () -> Unit, onRestore: () -> Unit, onCreate: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_old_title),
    body = stringResource(R.string.onboarding_old_body),
    header = {
        BadgeIcon(
            CoreUiR.drawable.ic_key,
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    },
    bottom = {
        PrimaryButton(stringResource(R.string.onboarding_old_enter_phrase), onImport)
        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.onboarding_restore_drive), style = MaterialTheme.typography.titleMedium)
        }
        TextButton(onClick = onCreate, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.onboarding_old_start_new))
        }
    },
) {
    if (address != null) {
        ListGroup {
            GroupedItem(
                headline = { Text(stringResource(R.string.onboarding_old_address)) },
                supporting = { Text(groupedAddress(address), fontFamily = FontFamily.Monospace) },
            )
        }
    }
}

@Composable
private fun WarningStep(onAccept: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_warning_title),
    body = stringResource(R.string.onboarding_warning_body),
    bottom = { PrimaryButton(stringResource(R.string.onboarding_warning_accept), onAccept) },
) {
    val cascade = rememberCascade()
    ListGroup {
        PointTile(CoreUiR.drawable.ic_info, R.string.onboarding_warning_point_paper, Modifier.cascade(cascade, 0))
        PointTile(CoreUiR.drawable.ic_shield, R.string.onboarding_warning_point_never_share, Modifier.cascade(cascade, 1), danger = true)
        PointTile(CoreUiR.drawable.ic_error, R.string.onboarding_warning_point_no_recovery, Modifier.cascade(cascade, 2), danger = true)
    }
    ExplainLink(TermIds.RECOVERY_PHRASE)
}

/** One short point on a tile with a tinted icon; [danger] uses the error tint. */
@Composable
private fun PointTile(@DrawableRes icon: Int, text: Int, modifier: Modifier = Modifier, danger: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    GroupedItem(
        modifier = modifier,
        leading = {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = if (danger) scheme.errorContainer else scheme.secondaryContainer,
                contentColor = if (danger) scheme.onErrorContainer else scheme.onSecondaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
                }
            }
        },
        headline = { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) },
    )
}

@Composable
internal fun PhraseStep(words: List<String>, retry: Boolean, onDone: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_phrase_title),
    body = stringResource(R.string.onboarding_phrase_body),
    bottom = { PrimaryButton(stringResource(R.string.onboarding_phrase_done), onDone) },
) {
    if (retry) {
        Text(
            stringResource(R.string.onboarding_phrase_retry),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    // Each word on its own tonal cell, numbered: easy to copy to paper in order.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        words.chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { col, word ->
                    val number = row * 2 + col + 1
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                            Text(
                                "$number",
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
private fun VerifyStep(step: OnboardingStep.Verify, onAnswer: (String) -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_verify_title),
    body = stringResource(R.string.onboarding_verify_progress, step.number, step.total),
    bottom = {},
) {
    Text(
        stringResource(R.string.onboarding_verify_question, step.question.position + 1),
        style = MaterialTheme.typography.titleLarge,
    )
    step.question.options.forEach { option ->
        FilledTonalButton(onClick = { onAnswer(option) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(option, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
internal fun PinStep(
    title: String,
    body: String?,
    entered: Int,
    error: String?,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Text on top, keypad at the bottom; in landscape the two don't fit and the whole screen scrolls.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(Modifier.height(32.dp))
                Text(title, style = MaterialTheme.typography.headlineMedium)
                if (body != null) {
                    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PinDots(entered = entered, length = PinRules.LENGTH, error = error != null && entered == 0)
                Spacer(Modifier.height(32.dp))
                PinPad(onDigit = onDigit, onBackspace = onBackspace)
            }
        }
    }
}

@Composable
private fun BiometricsStep(busy: Boolean, onEnable: () -> Unit, onSkip: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_biometrics_title),
    body = stringResource(R.string.onboarding_biometrics_body),
    bottom = {
        Button(onClick = onEnable, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.onboarding_biometrics_enable), style = MaterialTheme.typography.titleMedium)
        }
        TextButton(onClick = onSkip, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.onboarding_biometrics_skip), style = MaterialTheme.typography.titleMedium)
        }
    },
)

@Composable
private fun SavingStep() {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.onboarding_saving), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun DoneStep(imported: Boolean, onContinue: () -> Unit) = StepLayout(
    title = stringResource(if (imported) R.string.onboarding_done_imported_title else R.string.onboarding_done_title),
    header = {
        BadgeIcon(
            CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
        )
    },
    bottom = { PrimaryButton(stringResource(R.string.onboarding_done_continue), onContinue) },
)

@Composable
private fun ErrorStep(onRetry: () -> Unit) = StepLayout(
    title = stringResource(R.string.onboarding_error_title),
    body = stringResource(R.string.onboarding_error_body),
    bottom = { PrimaryButton(stringResource(R.string.onboarding_error_retry), onRetry) },
)

@Preview(showBackground = true)
@Composable
private fun PinStepPreview() {
    GalliumTheme {
        Surface {
            PinStep(
                title = "Create a PIN",
                body = "You'll use it to open the wallet and approve payments.",
                entered = 3,
                error = null,
                onDigit = {},
                onBackspace = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PhraseStepPreview() {
    GalliumTheme {
        PhraseStep(
            words = "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" "),
            retry = false,
            onDone = {},
        )
    }
}
