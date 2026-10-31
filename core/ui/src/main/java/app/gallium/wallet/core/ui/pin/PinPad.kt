package app.gallium.wallet.core.ui.pin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.R
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** One dot per PIN digit; filled dots show how many are typed. */
@Composable
fun PinDots(entered: Int, length: Int, modifier: Modifier = Modifier, error: Boolean = false) {
    val description = stringResource(R.string.pin_progress, entered, length)
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        repeat(length) { i ->
            val dot = Modifier.size(16.dp)
            Box(
                if (i < entered) dot.background(color, CircleShape) else dot.border(2.dp, color, CircleShape),
            )
        }
    }
}

/** Big digit keys for PIN entry. The system keyboard is never used, so keyboard apps can't see the PIN. */
@Composable
fun PinPad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val rows = listOf("123", "456", "789")
    Column(
        modifier.widthIn(max = 360.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { c -> PinKey(c.toString(), enabled, Modifier.weight(1f)) { onDigit(c) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.weight(1f))
            PinKey("0", enabled, Modifier.weight(1f)) { onDigit('0') }
            PinKey(
                label = "⌫",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                description = stringResource(R.string.pin_delete),
                onClick = onBackspace,
            )
        }
    }
}

@Composable
private fun PinKey(
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    description: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .height(64.dp)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PinPadPreview() {
    GalliumTheme {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {
            PinDots(entered = 2, length = 6)
            PinPad(onDigit = {}, onBackspace = {})
        }
    }
}
