package app.gallium.wallet.feature.tutorial

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.BadgeIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

/** The first-transfer tutorial. [onSend] opens Send to the given address with $1 filled in and tips on. */
@Composable
fun TutorialRoute(onClose: () -> Unit, onSend: (to: EvmAddress, amount: String) -> Unit, viewModel: TutorialViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipLabel = stringResource(R.string.tutorial_clip_label)
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { viewModel.onPause() }
    }
    TutorialScreen(
        step = step,
        onClose = onClose,
        onStart = viewModel::onStart,
        onOpenFaucet = { address ->
            // The faucet asks for the address: it's already on the clipboard when the page opens.
            copyAddress(context, clipLabel, address)
            viewModel.faucetUrl?.let { openUrl(context, it) }
        },
        onSkipReceive = viewModel::onSkipReceive,
        onContinue = viewModel::onContinue,
        onMoreDollars = viewModel::onMoreDollars,
        onSend = { address -> onSend(address, TutorialViewModel.SEND_AMOUNT) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TutorialScreen(
    step: TutorialStep,
    onClose: () -> Unit,
    onStart: () -> Unit = {},
    onOpenFaucet: (EvmAddress) -> Unit = {},
    onSkipReceive: () -> Unit = {},
    onContinue: () -> Unit = {},
    onMoreDollars: () -> Unit = {},
    onSend: (EvmAddress) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tutorial_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            StepTransition(step, key = { it::class }, motion = ::tutorialMotion) { current ->
                when (current) {
                    TutorialStep.Intro -> IntroStep(onStart, onClose)
                    is TutorialStep.Receive -> ReceiveStep(current, onOpenFaucet, onSkipReceive)
                    is TutorialStep.Received -> ReceivedStep(current, onContinue)
                    is TutorialStep.Send -> SendStep(current, onSend, onMoreDollars)
                    TutorialStep.Finished -> FinishedStep(onClose)
                }
            }
        }
    }
}

private fun tutorialMotion(from: TutorialStep, to: TutorialStep): StepMotion = when {
    to is TutorialStep.Received || to == TutorialStep.Finished -> StepMotion.Through
    order(to) >= order(from) -> StepMotion.Forward
    else -> StepMotion.Back
}

private fun order(step: TutorialStep): Int = when (step) {
    TutorialStep.Intro -> 0
    is TutorialStep.Receive -> 1
    is TutorialStep.Received -> 2
    is TutorialStep.Send -> 3
    TutorialStep.Finished -> 4
}

@Composable
private fun IntroStep(onStart: () -> Unit, onClose: () -> Unit) {
    StepLayout(
        centered = true,
        bottom = {
            BigButton(stringResource(R.string.tutorial_start), onStart)
            TextButton(onClick = onClose) { Text(stringResource(R.string.tutorial_not_now)) }
        },
    ) {
        BadgeIcon(CoreUiR.drawable.ic_lightbulb, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        Text(stringResource(R.string.tutorial_intro_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.tutorial_intro_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        ListGroup {
            Numbered(1, R.string.tutorial_intro_step_receive, R.string.tutorial_intro_step_receive_hint)
            Numbered(2, R.string.tutorial_intro_step_send, R.string.tutorial_intro_step_send_hint)
        }
    }
}

@Composable
private fun ReceiveStep(step: TutorialStep.Receive, onOpenFaucet: (EvmAddress) -> Unit, onSkip: () -> Unit) {
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.tutorial_open_faucet), { onOpenFaucet(step.address) })
            if (step.canSkip) {
                TextButton(onClick = onSkip) { Text(stringResource(R.string.tutorial_skip_receive)) }
            }
        },
    ) {
        Text(stringResource(R.string.tutorial_receive_title), style = MaterialTheme.typography.headlineSmall)
        TutorialHint(stringResource(R.string.tutorial_receive_hint))
        ListGroup {
            Numbered(1, R.string.tutorial_receive_step_open)
            Numbered(2, R.string.tutorial_receive_step_network)
            Numbered(3, R.string.tutorial_receive_step_paste)
        }
        ListGroup {
            GroupedItem(
                overline = { Text(stringResource(R.string.tutorial_your_address)) },
                headline = { Text(shortAddress(step.address), fontFamily = FontFamily.Monospace) },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                when {
                    step.offline -> stringResource(R.string.tutorial_offline)
                    else -> stringResource(R.string.tutorial_waiting)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (step.offline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (step.canSkip) {
            Text(
                stringResource(R.string.tutorial_already_have, DollarFormat.balance(step.balance!!)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReceivedStep(step: TutorialStep.Received, onContinue: () -> Unit) {
    StepLayout(centered = true, bottom = { BigButton(stringResource(R.string.tutorial_next_send), onContinue) }) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
            title = stringResource(R.string.tutorial_received_title, DollarFormat.balance(step.arrived)),
        ) {
            Text(stringResource(R.string.tutorial_received_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        TutorialHint(stringResource(R.string.tutorial_received_hint))
    }
}

@Composable
private fun SendStep(step: TutorialStep.Send, onSend: (EvmAddress) -> Unit, onMoreDollars: () -> Unit) {
    StepLayout(
        bottom = {
            BigButton(
                stringResource(R.string.tutorial_send_button),
                { onSend(step.address) },
                enabled = step.enough,
                busy = step.enough && !step.ready,
            )
            if (!step.enough) {
                OutlinedButton(onClick = onMoreDollars, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text(stringResource(R.string.tutorial_more_dollars))
                }
            }
        },
    ) {
        Text(stringResource(R.string.tutorial_send_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.tutorial_send_body), style = MaterialTheme.typography.bodyLarge)
        ListGroup {
            Numbered(1, R.string.tutorial_send_step_address)
            Numbered(2, R.string.tutorial_send_step_amount)
            Numbered(3, R.string.tutorial_send_step_confirm)
        }
        when {
            !step.enough -> Text(
                stringResource(R.string.tutorial_not_enough, DollarFormat.balance(TutorialViewModel.NEEDED), DollarFormat.balance(step.balance)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            step.offline -> Text(
                stringResource(R.string.tutorial_offline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun FinishedStep(onClose: () -> Unit) {
    StepLayout(centered = true, bottom = { BigButton(stringResource(R.string.tutorial_finish), onClose) }) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
            title = stringResource(R.string.tutorial_finished_title),
        ) {
            Text(stringResource(R.string.tutorial_finished_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        TutorialHint(stringResource(R.string.tutorial_finished_hint))
    }
}

/** One numbered instruction: the number in a circle, what to do, and optionally why. */
@Composable
private fun Numbered(number: Int, text: Int, hint: Int? = null) {
    GroupedItem(
        leading = {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) { Text(number.toString(), style = MaterialTheme.typography.titleSmall) }
            }
        },
        headline = { Text(stringResource(text)) },
        supporting = hint?.let { { Text(stringResource(it)) } },
    )
}

private fun copyAddress(context: Context, label: String, address: EvmAddress) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    // Public, so not marked sensitive (like on Receive).
    clipboard.setPrimaryClip(ClipData.newPlainText(label, address.checksummed))
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
