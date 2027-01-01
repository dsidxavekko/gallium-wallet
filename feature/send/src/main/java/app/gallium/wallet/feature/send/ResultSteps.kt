package app.gallium.wallet.feature.send

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.receipt.Receipt
import app.gallium.wallet.core.ui.receipt.ReceiptDialog

@Composable
internal fun DoneStep(
    step: SendStep.Done,
    onClose: () -> Unit,
    onSaveContact: (String) -> Unit = {},
    hint: String? = null,
    onSendRest: () -> Unit = {},
    onRemoveReminder: () -> Unit = {},
    /** Null when there is nothing to make a receipt of (yet). */
    receipt: Receipt? = null,
) {
    val context = LocalContext.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    if (sharing && receipt != null) ReceiptDialog(receipt, onDismiss = { sharing = false })
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming && step.recipientName == null) {
        ContactNameDialog(
            address = step.to,
            error = when (val problem = step.saveProblem) {
                null, SaveContact.Saved -> null
                SaveContact.BadName -> stringResource(CoreUiR.string.contact_bad_name)
                is SaveContact.NameTaken -> stringResource(CoreUiR.string.contact_name_taken)
            },
            onSave = onSaveContact,
            onDismiss = { naming = false },
        )
    }
    StepLayout(
        centered = true,
        bottom = {
            if (step.testSent) {
                BigButton(
                    text = step.rest?.let { stringResource(R.string.send_rest_button_amount, AssetFormat.amount(step.asset, it)) }
                        ?: stringResource(R.string.send_rest_button),
                    onClick = onSendRest,
                    busy = step.quotingRest,
                )
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.send_close))
                }
            } else {
                BigButton(stringResource(R.string.send_close), onClose)
            }
            // In the tutorial the money went to the user's own address: nothing to save.
            if (step.recipientName == null && hint == null) {
                OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.send_save_contact))
                }
            }
            if (receipt != null) {
                OutlinedButton(onClick = { sharing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(CoreUiR.string.receipt_share))
                }
            }
            TextButton(onClick = { openUrl(context, step.result.explorerUrl) }) { Text(stringResource(R.string.send_view_explorer)) }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
            title = stringResource(
                if (step.testSent) R.string.send_test_done_title else R.string.send_done_title,
                AssetFormat.exact(step.asset, step.amount),
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                step.recipientName?.let { ContactAvatar(it, Modifier.size(32.dp)) }
                Text(
                    stringResource(R.string.send_done_to, step.recipientName ?: shortAddress(step.to)),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = if (step.recipientName == null) FontFamily.Monospace else null,
                )
            }
        }
        hint?.let { TutorialHint(it) }
        if (step.testSent) {
            Text(
                stringResource(R.string.send_test_done_note),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            step.restError?.let {
                Text(
                    stringResource(it.message()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
        step.reminderLeft?.let { reminder ->
            // Sent differently from the reminder: it is still saved, and could be paid again by mistake.
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.send_reminder_left, AssetFormat.exact(reminder.asset, reminder.amount)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onRemoveReminder, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.send_reminder_remove))
                    }
                }
            }
        }
        if (!step.result.confirmed) {
            Text(
                stringResource(R.string.send_done_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun CountdownStep(step: SendStep.Countdown, onCancel: () -> Unit) {
    val total = Countdown.SECONDS
    // The ring runs down smoothly over the whole count, so it reaches empty just as the payment goes out.
    val progress = remember { Animatable(step.secondsLeft / total.toFloat()) }
    // Screenshots turn entrance animations off, so they show the start of the count.
    val animated = LocalEntranceAnimations.current
    LaunchedEffect(Unit) {
        if (animated) progress.animateTo(0f, tween(step.secondsLeft * 1_000, easing = LinearEasing))
    }
    val review = step.review
    StepLayout(
        centered = true,
        bottom = { BigButton(stringResource(R.string.send_countdown_cancel), onCancel) },
    ) {
        Box(Modifier.size(144.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.fillMaxSize(),
                strokeWidth = 8.dp,
                gapSize = 0.dp,
            )
            Text(
                step.secondsLeft.toString(),
                style = MaterialTheme.typography.displayLarge,
            )
        }
        Text(
            stringResource(R.string.send_countdown_title, AssetFormat.exact(review.asset, review.amount)),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.send_countdown_to, review.recipientName ?: shortAddress(review.recipient)),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.send_countdown_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun FailedStep(step: SendStep.Failed, onClose: () -> Unit) {
    val context = LocalContext.current
    StepLayout(
        centered = true,
        bottom = {
            val label = if (step.result.reason == SendFailure.Unknown) R.string.send_close else R.string.send_try_again
            BigButton(stringResource(label), onClose)
            step.result.explorerUrl?.let { url ->
                TextButton(onClick = { openUrl(context, url) }) { Text(stringResource(R.string.send_view_explorer)) }
            }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_error,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            // Not "Not sent" when that isn't known.
            title = stringResource(if (step.result.reason == SendFailure.Unknown) R.string.send_unknown_title else R.string.send_failed_title),
        ) {
            Text(
                stringResource(
                    when (step.result.reason) {
                        SendFailure.NotSent -> R.string.send_failed_not_sent
                        SendFailure.Reverted -> R.string.send_failed_reverted
                        SendFailure.Unknown -> if (step.interrupted) R.string.send_interrupted else R.string.send_failed_unknown
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}
