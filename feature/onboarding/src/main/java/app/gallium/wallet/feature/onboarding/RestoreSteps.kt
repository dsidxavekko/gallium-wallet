package app.gallium.wallet.feature.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.NoKeyboardLearning

/** Restore from Google Drive: the steps before the usual "confirm address, PIN, save" of an import. */
@Composable
internal fun RestoreIntroStep(onContinue: () -> Unit) = RestoreFrame(
    title = stringResource(R.string.onboarding_restore_title),
    body = stringResource(R.string.onboarding_restore_body),
    bottom = { BigButton(stringResource(R.string.onboarding_restore_continue), onContinue) },
)

@Composable
internal fun RestoreWaitingStep(text: Int, onRetry: (() -> Unit)? = null) = RestoreFrame(
    title = null,
    body = null,
    bottom = {
        if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.onboarding_restore_ask_again)) }
    },
    centered = true,
) {
    CircularProgressIndicator()
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
internal fun RestorePasswordStep(wrong: Boolean, onSubmit: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    RestoreFrame(
        title = stringResource(R.string.onboarding_restore_password_title),
        body = stringResource(R.string.onboarding_restore_password_body),
        bottom = {
            BigButton(stringResource(R.string.onboarding_restore_open), {
                onSubmit(password.toCharArray())
                password = ""
            }, enabled = password.isNotEmpty())
        },
    ) {
        NoKeyboardLearning {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.onboarding_restore_password_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                isError = wrong,
                supportingText = if (wrong) {
                    { Text(stringResource(R.string.onboarding_restore_wrong)) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun RestoreFailedStep(reason: RestoreFailure, onBack: () -> Unit) = RestoreFrame(
    title = stringResource(R.string.onboarding_restore_failed_title),
    body = stringResource(
        when (reason) {
            RestoreFailure.Google -> R.string.onboarding_restore_failed_google
            RestoreFailure.NoBackup -> R.string.onboarding_restore_failed_none
            RestoreFailure.Damaged -> R.string.onboarding_restore_failed_damaged
            RestoreFailure.Network -> R.string.onboarding_restore_failed_network
        },
    ),
    bottom = { BigButton(stringResource(R.string.onboarding_restore_back), onBack) },
)

@Composable
private fun RestoreFrame(
    title: String?,
    body: String?,
    bottom: @Composable () -> Unit,
    centered: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = if (centered) Arrangement.spacedBy(16.dp, Alignment.CenterVertically) else Arrangement.spacedBy(16.dp),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            if (!centered) Spacer(Modifier.height(32.dp))
            if (title != null) Text(title, style = MaterialTheme.typography.headlineMedium)
            if (body != null) Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
        bottom()
    }
}
