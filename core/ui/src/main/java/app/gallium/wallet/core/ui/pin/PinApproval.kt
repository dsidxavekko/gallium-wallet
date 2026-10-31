package app.gallium.wallet.core.ui.pin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.R
import app.gallium.wallet.core.ui.SecureWindow

/**
 * PIN pad that approves a signature. [wrongTriesLeft] is set after a wrong PIN; [lockedOut] while the
 * wrong-PIN pause runs.
 */
@Composable
fun PinApproval(
    title: String,
    entered: Int,
    length: Int,
    wrongTriesLeft: Int?,
    lockedOut: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
) = SecureWindow {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            val message = when {
                lockedOut -> stringResource(R.string.approve_pin_locked)
                wrongTriesLeft != null -> pluralStringResource(R.plurals.approve_pin_wrong, wrongTriesLeft, wrongTriesLeft)
                else -> ""
            }
            Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            PinDots(entered = entered, length = length, error = lockedOut || wrongTriesLeft != null)
        }
        PinPad(onDigit = onDigit, onBackspace = onBackspace, enabled = !lockedOut)
    }
}
