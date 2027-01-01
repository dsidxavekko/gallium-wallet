package app.gallium.wallet.feature.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.TestTransfer
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.LookAlikeCard
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.TransactionPreviewCard
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.feeText
import app.gallium.wallet.core.ui.shortAddress

@Composable
internal fun ReviewStep(
    step: SendStep.Review,
    networkName: String,
    owner: EvmAddress,
    biometrics: Boolean,
    onSend: () -> Unit,
    onUsePin: () -> Unit,
    hint: String? = null,
    onTestFirst: () -> Unit = {},
    onSendLater: (() -> Unit)? = null,
    fromLink: Boolean = false,
) {
    // Every digit that will move: a "Max" with dust or a tiny requested amount is not rounded off here.
    val amount = AssetFormat.exact(step.asset, step.amount)
    val failing = step.preview?.simulation?.dryRun is DryRun.Fails
    // Nothing to sign until the person has seen what the transaction will do, nor while the test transfer is prepared.
    val ready = step.preview != null && !failing && !step.quoting
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.send_confirm, amount), onSend, enabled = ready)
            if (biometrics && ready) {
                TextButton(onClick = onUsePin, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_use_pin))
                }
            }
            if (onSendLater != null && ready) {
                TextButton(onClick = onSendLater, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_later))
                }
            }
        },
    ) {
        hint?.let { TutorialHint(it) }
        Text(
            stringResource(if (step.isTest) R.string.send_test_review_title else R.string.send_review_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (step.isTest) {
            Text(
                stringResource(R.string.send_test_review_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        step.lookAlike?.let { LookAlikeCard(it) }
        if (fromLink) FromLinkNote()
        step.scanNote?.let { ScanNoteText(it) }
        // The amount and the person first: the two things to get right.
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(amount, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    step.recipientName?.let { ContactAvatar(it, Modifier.size(32.dp), onTinted = true) }
                    Text(
                        stringResource(R.string.send_done_to, step.recipientName ?: shortAddress(step.recipient)),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = if (step.recipientName == null) FontFamily.Monospace else null,
                    )
                }
            }
        }
        ListGroup {
            // The recipient, not quote.to: for EURC / USYC the transaction goes to the token contract.
            GroupedItem(
                overline = { Text(stringResource(R.string.send_review_address)) },
                headline = { Text(groupedAddress(step.recipient), fontFamily = FontFamily.Monospace) },
            )
            step.note?.let { note ->
                GroupedItem(
                    leading = { Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    overline = { Text(stringResource(R.string.send_review_note)) },
                    headline = { Text(note) },
                    supporting = { Text(stringResource(R.string.send_review_note_private)) },
                )
            }
            DetailRows {
                DetailRow(
                    label = stringResource(R.string.send_review_fee),
                    // The likely fee, and the most the signed transaction allows when that can be more.
                    value = { Text(feeText(step.quote.expectedFee, step.quote.maxFee)) },
                    note = stringResource(R.string.send_review_fee_paid),
                    explain = TermIds.NETWORK_FEE,
                )
                DetailRow(label = stringResource(R.string.send_review_network), value = { Text(networkName) })
            }
        }
        if (step.testOffer && !step.isTest) {
            TestOfferCard(step, onTestFirst)
        }
        val preview = step.preview
        if (preview == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.send_checking), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            TransactionPreviewCard(preview, owner, showFee = false)
        }
    }
}

/** The second look at a big payment: the exact sum and the whole address. */
@Composable
internal fun BigPaymentDialog(review: SendStep.Review, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(CoreUiR.drawable.ic_warning), contentDescription = null) },
        title = { Text(stringResource(R.string.send_big_title, AssetFormat.exact(review.asset, review.amount))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.send_done_to, review.recipientName ?: shortAddress(review.recipient)), style = MaterialTheme.typography.titleMedium)
                Text(groupedAddress(review.recipient), fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.send_big_text))
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.send_big_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.send_big_back)) } },
    )
}

/** "First time sending here": offers a small test before the whole sum. */
@Composable
private fun TestOfferCard(step: SendStep.Review, onTestFirst: () -> Unit) {
    val test = AssetFormat.amount(step.asset, TestTransfer.amount(step.asset))
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.send_test_offer_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.send_test_offer_body, test), style = MaterialTheme.typography.bodyMedium)
            if (step.problem) {
                Text(
                    stringResource(R.string.send_test_offer_problem),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedButton(onClick = onTestFirst, enabled = !step.quoting, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (step.quoting) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.send_test_offer_button, test))
                }
            }
        }
    }
}
