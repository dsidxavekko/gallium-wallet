package app.gallium.wallet.feature.send

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.LookAlikeCard
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme

@Composable
internal fun RecipientStep(
    step: SendStep.Recipient,
    onChange: (String) -> Unit,
    onScan: () -> Unit,
    onContinue: () -> Unit,
    contacts: List<Contact> = emptyList(),
    onContact: (Contact) -> Unit = {},
    onLookAlikeChecked: (Boolean) -> Unit = {},
    hint: String? = null,
    /** The server's opinion, or null when this build has no server (the check is then not offered at all). */
    serverCheck: ServerCheck? = null,
    onCheckAddress: () -> Unit = {},
    /** Opened from a payment link in another app: said plainly, since a link can come from anyone. */
    fromLink: Boolean = false,
) {
    val typed = (Eip55.check(step.text.trim()) as? Eip55.Result.Valid)?.address
    val savedAs = typed?.let { address -> contacts.firstOrNull { it.address == address }?.name }
    val context = LocalContext.current
    StepLayout(bottom = { BigButton(stringResource(R.string.send_continue), onContinue, enabled = step.canContinue) }) {
        hint?.let { TutorialHint(it) }
        if (fromLink) FromLinkNote()
        Text(stringResource(R.string.send_to_title), style = MaterialTheme.typography.headlineSmall)
        val note = when (step.check) {
            RecipientCheck.BadFormat -> R.string.send_to_bad_format
            RecipientCheck.BadChecksum -> R.string.send_to_bad_checksum
            RecipientCheck.Unverified -> R.string.send_to_unverified
            RecipientCheck.Own -> R.string.send_to_own
            RecipientCheck.ZeroAddress -> R.string.send_to_zero
            RecipientCheck.Empty, RecipientCheck.Ok -> null
        }
        val isError = step.check == RecipientCheck.BadChecksum || step.check == RecipientCheck.ZeroAddress ||
            (step.check == RecipientCheck.BadFormat && step.text.length >= ADDRESS_LENGTH)
        OutlinedTextField(
            value = step.text,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.send_to_label)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            isError = isError,
            supportingText = when {
                savedAs != null && step.check != RecipientCheck.BadChecksum -> { { Text(stringResource(R.string.send_to_saved_as, savedAs)) } }
                // A half-typed address (or a name being searched) isn't an error yet; say so only once it's full length.
                note == null || (step.check == RecipientCheck.BadFormat && step.text.length < ADDRESS_LENGTH) -> null
                else -> { { Text(stringResource(note)) } }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            minLines = 2,
        )
        // The warning grows in under the field, so the eye catches that something new appeared.
        AnimatedVisibility(step.lookAlike != null, enter = noteEnter, exit = noteExit) {
            val lookAlike = remember { mutableStateOf(step.lookAlike) }.apply { step.lookAlike?.let { value = it } }.value
            if (lookAlike != null) LookAlikeCard(lookAlike, checked = step.lookAlikeChecked, onCheckedChange = onLookAlikeChecked)
        }
        if (serverCheck != null && typed != null && step.check in setOf(RecipientCheck.Ok, RecipientCheck.Unverified)) {
            ServerCheckSection(serverCheck, typed, onCheckAddress)
        }
        step.scanNote?.let { ScanNoteText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconTonalButton(
                CoreUiR.drawable.ic_content_paste,
                stringResource(R.string.send_paste),
                onClick = { readClipboard(context)?.let(onChange) },
                modifier = Modifier.weight(1f),
            )
            IconTonalButton(CoreUiR.drawable.ic_qr_code_scanner, stringResource(R.string.send_scan), onClick = onScan, modifier = Modifier.weight(1f))
        }
        val matches = if (typed != null) emptyList() else filterContacts(contacts, step.text)
        if (matches.isNotEmpty()) {
            Column {
                SectionHeader(stringResource(R.string.send_contacts))
                ListGroup {
                    matches.forEach { contact ->
                        GroupedItem(
                            leading = { ContactAvatar(contact.name) },
                            headline = { Text(contact.name) },
                            supporting = { Text(shortAddress(contact.address), fontFamily = FontFamily.Monospace) },
                            onClick = { onContact(contact) },
                        )
                    }
                }
            }
        }
    }
}

/** "Check this address": a button, then a coloured card with the server's one-line opinion. Advice only. */
@Composable
private fun ServerCheckSection(state: ServerCheck, typed: EvmAddress, onCheck: () -> Unit) {
    // A result belongs to one address: a different one in the field shows the button again.
    val shown = if (state is ServerCheck.Done && state.address != typed) ServerCheck.Idle else state
    when (shown) {
        ServerCheck.Idle -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.send_check_button)) }
            Text(
                stringResource(R.string.send_check_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ServerCheck.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.send_check_checking), style = MaterialTheme.typography.bodyMedium)
        }
        ServerCheck.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.send_check_failed), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onCheck) { Text(stringResource(R.string.send_check_retry)) }
        }
        is ServerCheck.Done -> {
            val colors = GalliumTheme.colors
            val (container, content) = when (shown.risk.level) {
                RiskLevel.Green -> colors.successContainer to colors.onSuccessContainer
                RiskLevel.Yellow -> colors.warningContainer to colors.onWarningContainer
                RiskLevel.Red -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
            }
            val title = when (shown.risk.level) {
                RiskLevel.Green -> R.string.send_check_green
                RiskLevel.Yellow -> R.string.send_check_yellow
                RiskLevel.Red -> R.string.send_check_red
            }
            val fallback = when (shown.risk.level) {
                RiskLevel.Green -> R.string.send_check_green_text
                RiskLevel.Yellow -> R.string.send_check_yellow_text
                RiskLevel.Red -> R.string.send_check_red_text
            }
            Surface(color = container, contentColor = content, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                    Text(shown.risk.summary?.takeIf { LocalConfiguration.current.locales[0].language == "en" } ?: stringResource(fallback), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.send_check_not_a_promise), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

internal val noteEnter = fadeIn(tween(Motion.MEDIUM)) + expandVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate))
internal val noteExit = fadeOut(tween(Motion.SHORT)) + shrinkVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate))

/** Contacts matching what's typed: by name, or by address prefix ("0x58a5"). All of them when nothing is typed. */
internal fun filterContacts(contacts: List<Contact>, text: String): List<Contact> {
    val query = text.trim()
    if (query.isEmpty()) return contacts
    return if (query.startsWith("0x", ignoreCase = true)) {
        contacts.filter { it.address.checksummed.startsWith(query, ignoreCase = true) }
    } else {
        contacts.filter { it.name.contains(query, ignoreCase = true) }
    }
}

private const val ADDRESS_LENGTH = 42

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}

@Preview(showBackground = true)
@Composable
private fun RecipientPreview() {
    GalliumTheme {
        RecipientStep(
            step = SendStep.Recipient("0x70997970C51812dc3A010C7d01b50e0d17dc79c8", RecipientCheck.BadChecksum),
            onChange = {},
            onScan = {},
            onContinue = {},
        )
    }
}
