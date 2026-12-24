package app.gallium.wallet.feature.backup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.NoKeyboardLearning
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.rememberGoogleDriveAccess
import app.gallium.wallet.core.ui.theme.GalliumTheme

@Composable
fun CloudBackupRoute(onClose: () -> Unit, viewModel: CloudBackupViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    BackHandler { if (!viewModel.onBack()) onClose() }
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    // A rotation also stops the activity; the person is still there.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) viewModel.onStop() }

    val google = rememberGoogleDriveAccess(onToken = viewModel::onGoogleToken, onFailed = viewModel::onGoogleFailed)
    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.cloud_biometrics_title),
        cancelLabel = stringResource(R.string.backup_biometrics_cancel),
    )
    val approve: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { authenticator.authenticate(it, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin) }
        } else {
            approval.startPin()
        }
    }

    LaunchedEffect(step) {
        when (step) {
            CloudStep.Connecting -> if (viewModel.takeGoogleRequest()) google.request()
            CloudStep.Unlock -> if (viewModel.takeUnlockRequest()) approve()
            else -> Unit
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
    CloudBackupScreen(
        step = step,
        onBack = { if (!viewModel.onBack()) onClose() },
        onContinue = viewModel::onContinue,
        onUnlock = approve,
        onSubmit = viewModel::onSubmit,
        onReplace = viewModel::onReplace,
        onAskGoogle = google::request,
        onTryAgain = viewModel::onTryAgain,
        onDone = onClose,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudBackupScreen(
    step: CloudStep,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onUnlock: () -> Unit,
    onSubmit: (CharArray, CharArray) -> Unit,
    onTryAgain: () -> Unit,
    onDone: () -> Unit,
    onReplace: () -> Unit = {},
    onAskGoogle: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cloud_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            StepTransition(step, key = ::cloudKey, motion = ::cloudMotion) { current ->
                when (current) {
                    CloudStep.Intro -> CloudIntro(onContinue)
                    // The reply is lost if the screen went away while Google was deciding: the person can ask again.
                    CloudStep.Connecting -> Waiting(R.string.cloud_connecting, onRetry = onAskGoogle)
                    CloudStep.Unlock -> Waiting(R.string.cloud_unlocking, onRetry = onUnlock)
                    is CloudStep.Password -> SecureWindow { PasswordStep(current.error, onSubmit) }
                    CloudStep.Working -> Waiting(R.string.cloud_working)
                    CloudStep.Replace -> ReplaceStep(onReplace, onKeep = onTryAgain)
                    CloudStep.Saved -> SavedStep(onDone)
                    is CloudStep.Failed -> FailedStep(current.reason, onTryAgain, onDone)
                }
            }
        }
    }
}

private fun cloudKey(step: CloudStep): Any = step::class

private fun cloudMotion(from: CloudStep, to: CloudStep): StepMotion = when {
    to is CloudStep.Saved || to is CloudStep.Failed -> StepMotion.Through
    to is CloudStep.Intro -> StepMotion.Back
    else -> StepMotion.Forward
}

@Composable
private fun CloudIntro(onContinue: () -> Unit) = StepLayout(
    bottom = { BigButton(stringResource(R.string.cloud_continue), onContinue) },
) {
    Text(stringResource(R.string.cloud_intro_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.cloud_intro_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.cloud_intro_password),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Waiting(text: Int, onRetry: (() -> Unit)? = null) = StepLayout(
    centered = true,
    bottom = { if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.cloud_unlock_again)) } },
) {
    CircularProgressIndicator()
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
private fun PasswordStep(error: PasswordError?, onSubmit: (CharArray, CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.cloud_save), {
                onSubmit(password.toCharArray(), repeat.toCharArray())
                password = ""
                repeat = ""
            }, enabled = password.isNotEmpty() && repeat.isNotEmpty())
        },
    ) {
        Text(stringResource(R.string.cloud_password_title), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(R.string.cloud_password_warning),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
        NoKeyboardLearning {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.cloud_password_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                isError = error == PasswordError.TooShort || error == PasswordError.Weak,
                supportingText = { Text(stringResource(R.string.cloud_password_rule)) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = repeat,
                onValueChange = { repeat = it },
                label = { Text(stringResource(R.string.cloud_password_repeat)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                isError = error == PasswordError.Mismatch,
                supportingText = error?.let { { Text(
                    stringResource(
                        when (it) {
                            PasswordError.Mismatch -> R.string.cloud_error_mismatch
                            PasswordError.Weak -> R.string.cloud_error_weak
                            PasswordError.TooShort -> R.string.cloud_error_short
                        },
                    ),
                ) } },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ReplaceStep(onReplace: () -> Unit, onKeep: () -> Unit) = StepLayout(
    centered = true,
    bottom = {
        // Keeping what is there is the big button: replacing cannot be undone.
        BigButton(stringResource(R.string.cloud_replace_keep), onKeep)
        TextButton(onClick = onReplace) {
            Text(
                stringResource(R.string.cloud_replace_confirm),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    },
) {
    ResultHeader(
        icon = CoreUiR.drawable.ic_warning,
        container = GalliumTheme.colors.warningContainer,
        content = GalliumTheme.colors.onWarningContainer,
        title = stringResource(R.string.cloud_replace_title),
    ) {
        Text(
            stringResource(R.string.cloud_replace_body),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SavedStep(onDone: () -> Unit) = StepLayout(
    centered = true,
    bottom = { BigButton(stringResource(R.string.backup_done), onDone) },
) {
    ResultHeader(
        icon = CoreUiR.drawable.ic_check,
        container = GalliumTheme.colors.successContainer,
        content = GalliumTheme.colors.onSuccessContainer,
        title = stringResource(R.string.cloud_saved_title),
    ) {
        Text(stringResource(R.string.cloud_saved_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
private fun FailedStep(reason: CloudFailure, onTryAgain: () -> Unit, onDone: () -> Unit) = StepLayout(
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
        title = stringResource(R.string.cloud_failed_title),
    ) {
        Text(
            stringResource(if (reason == CloudFailure.Google) R.string.cloud_failed_google else R.string.cloud_failed_upload),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}
