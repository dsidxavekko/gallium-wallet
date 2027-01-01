package app.gallium.wallet.feature.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.amount.AmountDisplay
import app.gallium.wallet.core.ui.amount.AmountKeys
import app.gallium.wallet.core.ui.amount.AssetChoice
import app.gallium.wallet.core.ui.pin.NumberPad
import app.gallium.wallet.core.ui.shortAddress

@Composable
internal fun AmountStep(
    step: SendStep.Amount,
    onAsset: (Asset) -> Unit,
    onChange: (String) -> Unit,
    onMax: () -> Unit,
    onContinue: () -> Unit,
    recipientName: String? = null,
    hint: String? = null,
    onRecipient: () -> Unit = {},
    onNote: (String) -> Unit = {},
    onAddNote: () -> Unit = {},
) {
    val who = recipientName ?: shortAddress(step.to)
    val focusManager = LocalFocusManager.current
    // While the note is being written the system keyboard is up, so our own keypad makes room for it.
    var writingNote by remember { mutableStateOf(false) }
    StepLayout(
        bottom = {
            // Our own keypad: it stays in place under the amount, and can only type an amount.
            if (!writingNote) {
                NumberPad(
                    onKey = { onChange(AmountKeys.type(step.text, it)) },
                    onBackspace = { onChange(AmountKeys.backspace(step.text)) },
                    enabled = !step.quoting,
                    decimalPoint = true,
                    keyHeight = 56.dp,
                )
                Spacer(Modifier.height(8.dp))
            }
            BigButton(
                stringResource(R.string.send_continue),
                onContinue,
                enabled = step.balance != null && step.text.isNotBlank(),
                // A note already written waits for its recipient's key.
                busy = step.quoting || (step.noteAvailability == NoteAvailability.Checking && step.note.isNotBlank()),
            )
        },
    ) {
        hint?.let { TutorialHint(it) }
        RecipientChip(step.to, recipientName, onRecipient)
        step.scanNote?.let { ScanNoteText(it) }
        Text(stringResource(R.string.send_amount_title), style = MaterialTheme.typography.headlineSmall)
        // Only when there's something to choose: most people hold just dollars.
        if (step.choices.size > 1) AssetChoice(step.choices, step.asset, enabled = !step.quoting, onAsset)
        Surface(
            // Tapping the amount goes back to typing it.
            onClick = { focusManager.clearFocus() },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = groupTileColor(),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AmountDisplay(step.asset, step.text, isError = step.error != null)
                step.error?.let { error ->
                    Text(
                        stringResource(error.message()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = step.balance?.let { stringResource(R.string.send_available, AssetFormat.balance(step.asset, it)) } ?: "…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AssistChip(
                        onClick = onMax,
                        enabled = step.balance != null && !step.quoting,
                        label = { Text(stringResource(R.string.send_max)) },
                    )
                }
            }
        }
        NoteField(step, who, onNote = onNote, onAddNote = onAddNote, onFocus = { writingNote = it })
        if (step.asset == Asset.USYC) {
            Text(
                stringResource(R.string.send_usyc_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The note: "Add a note" first (only then is the recipient's key looked up), then a plain text field right under the
 * amount ("only Anna can read it"). For someone who can't get notes it says so, and where notes aren't possible at all
 * (own address, the tutorial) nothing is shown. A note already written stays in sight until it can be sent or is removed.
 */
@Composable
private fun NoteField(step: SendStep.Amount, who: String, onNote: (String) -> Unit, onAddNote: () -> Unit, onFocus: (Boolean) -> Unit) {
    // Set by the tap on "Add a note", so the field that follows opens ready for typing.
    var asked by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    when {
        step.canNote -> {
            LaunchedEffect(Unit) {
                if (asked) focusRequester.requestFocus()
                asked = false
            }
            OutlinedTextField(
                value = step.note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                label = { Text(stringResource(R.string.send_note_add)) },
                leadingIcon = { Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null) },
                trailingIcon = if (step.note.isNotEmpty()) {
                    {
                        IconButton(onClick = { onNote("") }) {
                            Icon(painterResource(CoreUiR.drawable.ic_remove_circle), contentDescription = stringResource(R.string.send_note_remove))
                        }
                    }
                } else {
                    null
                },
                supportingText = {
                    val count = step.note.codePointCount(0, step.note.length)
                    Text(
                        if (focused) stringResource(R.string.send_note_only_they_count, who, count, NoteCipher.MAX_CHARS)
                        else stringResource(R.string.send_note_only_they, who),
                    )
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
        }
        step.noteAvailability == NoteAvailability.Offered -> TextButton(
            onClick = {
                asked = true
                onAddNote()
            },
        ) {
            Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.send_note_add))
        }
        step.noteAvailability == NoteAvailability.Checking -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(step.note.ifBlank { stringResource(R.string.send_note_add) }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        step.noteAvailability == NoteAvailability.Failed -> Column {
            Text(stringResource(R.string.send_note_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(
                onClick = {
                    asked = true
                    onAddNote()
                },
            ) { Text(stringResource(R.string.send_note_retry)) }
        }
        step.noteAvailability == NoteAvailability.NotYet -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                Text(stringResource(R.string.send_note_not_yet), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.send_note_not_yet_why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (!step.canNote && step.noteAvailability != NoteAvailability.Checking && step.note.isNotBlank()) {
        Column {
            Text(step.note, style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { onNote("") }) { Text(stringResource(R.string.send_note_remove)) }
        }
    }
}

/**
 * "To Anna" (or "To 0x7099…79c8") with the avatar: who the money goes to stays in sight while typing.
 * An input chip, since it holds what the person entered on the step before; tapping it goes back there.
 */
@Composable
private fun RecipientChip(to: EvmAddress, name: String?, onClick: () -> Unit) {
    InputChip(
        selected = false,
        onClick = onClick,
        label = {
            Text(
                stringResource(R.string.send_to_chip, name ?: shortAddress(to)),
                fontFamily = if (name == null) FontFamily.Monospace else null,
            )
        },
        avatar = name?.let { { ContactAvatar(it, Modifier.size(InputChipDefaults.AvatarSize)) } },
    )
}
