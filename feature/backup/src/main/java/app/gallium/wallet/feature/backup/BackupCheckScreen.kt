package app.gallium.wallet.feature.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.theme.GalliumTheme

@Composable
fun BackupCheckRoute(onClose: () -> Unit, viewModel: BackupCheckViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    BackHandler { if (!viewModel.onBack()) onClose() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.backup_biometrics_title),
        cancelLabel = stringResource(R.string.backup_biometrics_cancel),
    )
    val approve: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { authenticator.authenticate(it, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin) }
        } else {
            approval.startPin()
        }
    }

    val pin = approvalState as? SigningApproval.State.Pin
    if (pin != null) {
        PinApproval(
            title = stringResource(R.string.backup_pin_title),
            entered = pin.entered,
            length = PinRules.LENGTH,
            wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
            lockedOut = pin.message is PinCheck.LockedOut,
            onDigit = approval::onDigit,
            onBackspace = approval::onBackspace,
        )
        return
    }
    BackupCheckScreen(
        step = step,
        onBack = { if (!viewModel.onBack()) onClose() },
        onStart = approve,
        onAnswer = viewModel::onAnswer,
        onTryAgain = viewModel::onTryAgain,
        onDone = onClose,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupCheckScreen(
    step: BackupStep,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onAnswer: (String) -> Unit,
    onTryAgain: () -> Unit,
    onDone: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            StepTransition(step, key = ::stepKey, motion = ::stepMotion) { current ->
                when (current) {
                    BackupStep.Intro -> IntroStep(onStart)
                    // The choices are words of the phrase: no screenshots while they show.
                    is BackupStep.Question -> SecureWindow { QuestionStep(current, onAnswer) }
                    BackupStep.Passed -> PassedStep(onDone)
                    BackupStep.Failed -> FailedStep(onTryAgain, onDone)
                }
            }
        }
    }
}

/** Each question is its own screen; the others re-render in place. */
private fun stepKey(step: BackupStep): Any = if (step is BackupStep.Question) "question-${step.number}" else step::class

private fun stepMotion(from: BackupStep, to: BackupStep): StepMotion = when {
    to is BackupStep.Passed || to is BackupStep.Failed -> StepMotion.Through
    to is BackupStep.Intro -> StepMotion.Back
    else -> StepMotion.Forward
}

@Composable
private fun IntroStep(onStart: () -> Unit) = StepLayout(
    bottom = { BigButton(stringResource(R.string.backup_start), onStart) },
) {
    Text(stringResource(R.string.backup_intro_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.backup_intro_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.backup_intro_privacy),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QuestionStep(step: BackupStep.Question, onAnswer: (String) -> Unit) = StepLayout {
    Text(stringResource(R.string.backup_progress, step.number, step.total), style = MaterialTheme.typography.labelLarge)
    Text(stringResource(R.string.backup_question, step.question.position + 1), style = MaterialTheme.typography.headlineMedium)
    step.question.options.forEach { option ->
        FilledTonalButton(onClick = { onAnswer(option) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(option, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun PassedStep(onDone: () -> Unit) = StepLayout(
    centered = true,
    bottom = { BigButton(stringResource(R.string.backup_done), onDone) },
) {
    ResultHeader(
        icon = CoreUiR.drawable.ic_check,
        container = GalliumTheme.colors.successContainer,
        content = GalliumTheme.colors.onSuccessContainer,
        title = stringResource(R.string.backup_passed_title),
    ) {
        Text(stringResource(R.string.backup_passed_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
private fun FailedStep(onTryAgain: () -> Unit, onDone: () -> Unit) = StepLayout(
    centered = true,
    bottom = {
        BigButton(stringResource(R.string.backup_try_again), onTryAgain)
        TextButton(onClick = onDone) { Text(stringResource(R.string.backup_close)) }
    },
) {
    ResultHeader(
        icon = CoreUiR.drawable.ic_warning,
        container = GalliumTheme.colors.warningContainer,
        content = GalliumTheme.colors.onWarningContainer,
        title = stringResource(R.string.backup_failed_title),
    ) {
        Text(stringResource(R.string.backup_failed_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}
