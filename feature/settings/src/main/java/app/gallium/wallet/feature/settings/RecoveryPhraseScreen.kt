package app.gallium.wallet.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BadgeIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Settings → "Show recovery phrase". No clipboard anywhere here: the phrase is written on paper. */
@Composable
fun RecoveryPhraseRoute(onClose: () -> Unit, viewModel: RecoveryPhraseViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    BackHandler { if (!viewModel.onBack()) onClose() }
    // Leaving the app hides the words again: they are never left on screen in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.hide() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.phrase_title),
        cancelLabel = stringResource(R.string.phrase_biometrics_cancel),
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
            title = stringResource(R.string.phrase_pin_title),
            entered = pin.entered,
            length = PinRules.LENGTH,
            wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
            lockedOut = pin.message is PinCheck.LockedOut,
            onDigit = approval::onDigit,
            onBackspace = approval::onBackspace,
        )
        return
    }
    RecoveryPhraseScreen(step = step, onBack = { if (!viewModel.onBack()) onClose() }, onShow = approve, onDone = onClose)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecoveryPhraseScreen(step: PhraseStep, onBack: () -> Unit, onShow: () -> Unit, onDone: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.phrase_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (step) {
                PhraseStep.Warning -> WarningStep(onShow)
                // The words themselves: no screenshots, no screen recording.
                is PhraseStep.Words -> SecureWindow { WordsStep(step.words, onDone) }
            }
        }
    }
}

@Composable
private fun WarningStep(onShow: () -> Unit) = StepLayout(
    centered = true,
    bottom = { BigButton(stringResource(R.string.phrase_show), onShow) },
) {
    BadgeIcon(
        icon = CoreUiR.drawable.ic_warning,
        container = GalliumTheme.colors.warningContainer,
        content = GalliumTheme.colors.onWarningContainer,
    )
    Text(stringResource(R.string.phrase_warning_title), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.phrase_warning_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WordsStep(words: List<String>, onDone: () -> Unit) = StepLayout(
    bottom = { BigButton(stringResource(R.string.phrase_done), onDone) },
) {
    Text(
        stringResource(R.string.phrase_words_body),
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
