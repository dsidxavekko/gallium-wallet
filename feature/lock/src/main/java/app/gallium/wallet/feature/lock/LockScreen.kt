package app.gallium.wallet.feature.lock

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import app.gallium.wallet.core.ui.CenteredScrollColumn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.pin.PinDots
import app.gallium.wallet.core.ui.pin.PinPad
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Full-screen lock shown over the app until the PIN or biometrics are confirmed. */
@Composable
fun LockScreen(viewModel: LockViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.lock_biometrics_prompt_title),
        cancelLabel = stringResource(R.string.lock_biometrics_prompt_cancel),
    )
    val startBiometrics = {
        viewModel.biometricCipher()?.let { cipher ->
            authenticator.authenticate(cipher, viewModel::onBiometricAuthenticated, onCancel = {}, onUsePin = null)
        }
    }

    // Back must not reveal the app underneath: it just sends the app to the background.
    BackHandler { activity?.moveTaskToBack(true) }

    LaunchedEffect(Unit) {
        viewModel.onShown()
        if (viewModel.state.value.biometricsEnabled) lifecycle.withResumed { startBiometrics() }
    }

    // Successful checks reset the pad and reveal Home through the parent composition.
    // Commit the same pad reset before publishing a rejection in this dialog.
    var showMessage by remember(state.message) { mutableStateOf(state.message !is LockMessage.WrongPin) }
    if (!showMessage) LaunchedEffect(state.message) { showMessage = true }

    SecureWindow {
        LockContent(
            state = if (showMessage) state else state.copy(message = null),
            onDigit = viewModel::onDigit,
            onBackspace = viewModel::onBackspace,
            onBiometrics = { startBiometrics() },
        )
    }
}

@Composable
internal fun LockContent(
    state: LockUiState,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onBiometrics: () -> Unit,
) {
    var showForgot by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Scrolls at a large font size, so the title and the wrong-PIN message are never cut off above the pad.
            CenteredScrollColumn(Modifier.weight(1f).fillMaxWidth()) {
                // Whose lock screen this is: the app's mark, as on the welcome screen.
                Surface(
                    modifier = Modifier.size(64.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(CoreUiR.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(32.dp))
                    }
                }
                Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = messageText(state.message).orEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                if (state.checking) {
                    CircularProgressIndicator()
                } else {
                    PinDots(entered = state.entered, length = PinRules.LENGTH, error = state.message != null)
                }
            }
            PinPad(onDigit = onDigit, onBackspace = onBackspace, enabled = state.canType)
            Spacer(Modifier.height(8.dp))
            if (state.biometricsEnabled) {
                TextButton(onClick = onBiometrics, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.lock_use_biometrics), style = MaterialTheme.typography.titleMedium)
                }
            }
            TextButton(onClick = { showForgot = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.lock_forgot_pin))
            }
        }
    }
    if (showForgot) {
        AlertDialog(
            onDismissRequest = { showForgot = false },
            title = { Text(stringResource(R.string.lock_forgot_title)) },
            text = { Text(stringResource(R.string.lock_forgot_body)) },
            confirmButton = {
                TextButton(onClick = { showForgot = false }) { Text(stringResource(R.string.lock_forgot_ok)) }
            },
        )
    }
}

@Composable
private fun messageText(message: LockMessage?): String? = when (message) {
    null -> null
    is LockMessage.WrongPin -> if (message.freeAttemptsLeft > 0) {
        pluralStringResource(R.plurals.lock_wrong_pin_tries_left, message.freeAttemptsLeft, message.freeAttemptsLeft)
    } else {
        stringResource(R.string.lock_wrong_pin)
    }
    is LockMessage.Wait -> stringResource(R.string.lock_wait, formatWait(message.seconds))
    LockMessage.CheckFailed -> stringResource(R.string.lock_check_failed)
    LockMessage.Unreadable -> stringResource(R.string.lock_unreadable)
}

@Preview(showBackground = true)
@Composable
private fun LockContentPreview() {
    GalliumTheme {
        LockContent(
            state = LockUiState(entered = 2, message = LockMessage.WrongPin(3), biometricsEnabled = true),
            onDigit = {},
            onBackspace = {},
            onBiometrics = {},
        )
    }
}
