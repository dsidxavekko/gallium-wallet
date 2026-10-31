package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.crypto.EvmAddress

/**
 * Name an address: "Save as contact" after a send, from history, or renaming in Contacts.
 * The full address is shown so the user names what they actually see. [error] comes from the last save attempt.
 * [onDelete] adds a "Delete" button (renaming an existing contact).
 */
@Composable
fun ContactNameDialog(
    address: EvmAddress,
    initialName: String = "",
    error: String? = null,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initialName.isEmpty()) R.string.contact_save_title else R.string.contact_edit_title)) },
        text = {
            Column {
                Text(
                    groupedAddress(address),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.contact_name)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.contact_save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.contact_delete), color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.contact_cancel)) }
            }
        },
    )
}

/** Full address in groups of 4 ("0x7099 7970 C518 …"), to compare piece by piece. */
fun groupedAddress(address: EvmAddress): String =
    "0x" + address.checksummed.removePrefix("0x").chunked(4).joinToString(" ")

/**
 * A round badge with the contact's first letter, tinted by the name so different people look different.
 * [onTinted] is for avatars sitting on a coloured card or chip: a plain surface badge that never blends in.
 */
@Composable
fun ContactAvatar(name: String, modifier: Modifier = Modifier, onTinted: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val tints = listOf(
        scheme.primaryContainer to scheme.onPrimaryContainer,
        scheme.tertiaryContainer to scheme.onTertiaryContainer,
        scheme.secondaryContainer to scheme.onSecondaryContainer,
    )
    val (container, content) = if (onTinted) {
        scheme.surface to scheme.primary
    } else {
        tints[Math.floorMod(name.trim().lowercase().hashCode(), tints.size)]
    }
    LetterBadge(name.trim().firstOrNull()?.uppercase() ?: "?", container, content, modifier)
}
