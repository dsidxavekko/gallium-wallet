package app.gallium.wallet.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Settings → "Send feedback" (see [FeedbackViewModel]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackScreen(onClose: () -> Unit, viewModel: FeedbackViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feedback_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        FeedbackContent(
            state = state,
            onTextChange = viewModel::onTextChange,
            onSend = { viewModel.onSend(version) },
            onDone = onClose,
            modifier = Modifier.padding(padding).imePadding(),
        )
    }
}

@Composable
internal fun FeedbackContent(
    state: FeedbackState,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.step == FeedbackStep.Sent) {
        StepLayout(modifier, centered = true, bottom = { BigButton(stringResource(R.string.feedback_done), onClick = onDone) }) {
            ResultHeader(
                CoreUiR.drawable.ic_check,
                GalliumTheme.colors.successContainer,
                GalliumTheme.colors.onSuccessContainer,
                title = stringResource(R.string.feedback_sent_title),
            )
        }
        return
    }
    val sending = state.step == FeedbackStep.Sending
    StepLayout(
        modifier,
        bottom = { BigButton(stringResource(R.string.feedback_send), onClick = onSend, enabled = state.canSend, busy = sending) },
    ) {
        Text(stringResource(R.string.feedback_intro), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = state.text,
            onValueChange = onTextChange,
            enabled = !sending,
            label = { Text(stringResource(R.string.feedback_field_label)) },
            isError = state.looksSecret,
            supportingText = {
                Text(
                    stringResource(R.string.feedback_counter, state.text.length, InboxApi.FEEDBACK_MAX),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.End,
                )
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 5,
            modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
        )
        when {
            state.looksSecret -> FeedbackProblem(stringResource(R.string.feedback_secret_warning))
            state.failed -> FeedbackProblem(stringResource(R.string.feedback_failed))
        }
        Text(
            stringResource(R.string.feedback_privacy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FeedbackProblem(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
