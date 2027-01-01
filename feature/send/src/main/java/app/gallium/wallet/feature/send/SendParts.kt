package app.gallium.wallet.feature.send

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

/** A tonal button with a leading icon (Paste, Scan QR). */
@Composable
internal fun IconTonalButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }
}

/** "Filled in from a payment link": a link can be sent by anyone, so the address deserves a second look. */
@Composable
internal fun FromLinkNote() {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            stringResource(R.string.send_from_link),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** A warning about the scanned code, in the error colour; shown on every step up to signing. */
@Composable
internal fun ScanNoteText(note: ScanNote) {
    Text(
        when (note) {
            is ScanNote.OtherNetwork -> stringResource(R.string.send_scan_other_network, note.chainId)
            ScanNote.OtherToken -> stringResource(R.string.send_scan_other_token)
            ScanNote.NotAnAddress -> stringResource(R.string.send_scan_not_address)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

internal fun AmountError.message(): Int = when (this) {
    AmountError.NotANumber -> R.string.send_amount_not_a_number
    AmountError.Zero -> R.string.send_amount_zero
    AmountError.MoreThanBalance -> R.string.send_amount_too_much
    AmountError.NotEnoughForFee -> R.string.send_amount_fee
    AmountError.NoteNotPossible -> R.string.send_note_blocked
    AmountError.NoUsdcForFee -> R.string.send_amount_no_usdc
    AmountError.Network -> R.string.send_amount_network
}

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
