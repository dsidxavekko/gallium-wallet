package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlike
import app.gallium.wallet.core.crypto.EvmAddress

/**
 * "This address only looks like Anna's": both addresses in full, the characters that differ underlined.
 * [checked] / [onCheckedChange] add the "I checked every character" tick (on the recipient step); without
 * [onCheckedChange] the card only warns (on the review step).
 */
@Composable
fun LookAlikeCard(
    lookAlike: LookAlike,
    modifier: Modifier = Modifier,
    checked: Boolean = false,
    onCheckedChange: ((Boolean) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = scheme.error)
                Text(
                    stringResource(R.string.look_alike_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            Text(stringResource(R.string.look_alike_body), style = MaterialTheme.typography.bodyMedium)
            ExplainLink(TermIds.LOOK_ALIKE, Modifier.offset(x = (-12).dp))
            AddressLine(stringResource(R.string.look_alike_this), lookAlike.target, lookAlike.known.address)
            AddressLine(knownLabel(lookAlike.known.source), lookAlike.known.address, lookAlike.target)
            if (onCheckedChange != null) {
                Row(
                    Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = scheme.error, uncheckedColor = scheme.onErrorContainer, checkmarkColor = scheme.onError),
                    )
                    Text(stringResource(R.string.look_alike_checked), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun AddressLine(label: String, address: EvmAddress, other: EvmAddress) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(markDifferences(address, other), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
    }
}

/** "Anna's address", "Your own address", "An address you sent to", "An address that sent you money". */
@Composable
private fun knownLabel(source: KnownAddress.Source): String = when (source) {
    is KnownAddress.Source.Contact -> stringResource(R.string.look_alike_contact, source.name)
    KnownAddress.Source.Own -> stringResource(R.string.look_alike_own)
    KnownAddress.Source.SentTo -> stringResource(R.string.look_alike_sent_to)
    KnownAddress.Source.ReceivedFrom -> stringResource(R.string.look_alike_received_from)
}

/** [address] grouped by 4, like [groupedAddress], with the characters that differ from [other] bold and underlined. */
internal fun markDifferences(address: EvmAddress, other: EvmAddress): AnnotatedString {
    val a = address.checksummed.removePrefix("0x")
    val b = other.checksummed.removePrefix("0x").lowercase()
    return buildAnnotatedString {
        append("0x")
        a.forEachIndexed { i, c ->
            if (i > 0 && i % 4 == 0) append(' ')
            if (c.lowercaseChar() == b[i]) {
                append(c)
            } else {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(c) }
            }
        }
    }
}
