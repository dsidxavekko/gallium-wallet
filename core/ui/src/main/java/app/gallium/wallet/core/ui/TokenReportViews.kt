package app.gallium.wallet.core.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Severity
import app.gallium.wallet.core.chain.TokenFinding
import app.gallium.wallet.core.chain.TokenReport
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Icon and colours of a verdict: green for Circle's own, neutral for "no red flags", amber for caution, error for danger. */
data class VerdictStyle(@DrawableRes val icon: Int, val container: Color, val content: Color)

@Composable
fun verdictStyle(verdict: TokenReport.Verdict): VerdictStyle {
    val scheme = MaterialTheme.colorScheme
    return when (verdict) {
        TokenReport.Verdict.Official -> VerdictStyle(R.drawable.ic_check, GalliumTheme.colors.successContainer, GalliumTheme.colors.onSuccessContainer)
        TokenReport.Verdict.NoRedFlags -> VerdictStyle(R.drawable.ic_shield, scheme.secondaryContainer, scheme.onSecondaryContainer)
        TokenReport.Verdict.Caution -> VerdictStyle(R.drawable.ic_warning, GalliumTheme.colors.warningContainer, GalliumTheme.colors.onWarningContainer)
        TokenReport.Verdict.Danger -> VerdictStyle(R.drawable.ic_error, scheme.errorContainer, scheme.onErrorContainer)
    }
}

@Composable
fun verdictTitle(report: TokenReport): String = when (report.verdict) {
    TokenReport.Verdict.Official -> stringResource(R.string.token_verdict_official, report.official?.symbol.orEmpty())
    TokenReport.Verdict.NoRedFlags -> stringResource(R.string.token_verdict_no_red_flags)
    TokenReport.Verdict.Caution -> stringResource(R.string.token_verdict_caution)
    TokenReport.Verdict.Danger -> stringResource(R.string.token_verdict_danger)
}

@StringRes
fun TokenFinding.text(): Int = when (this) {
    TokenFinding.NotAContract -> R.string.token_finding_not_a_contract
    TokenFinding.NotAToken -> R.string.token_finding_not_a_token
    TokenFinding.ImitatesCircle -> R.string.token_finding_imitates_circle
    TokenFinding.ScamName -> R.string.token_finding_scam_name
    TokenFinding.TransferBlocked -> R.string.token_finding_transfer_blocked
    TokenFinding.MentionsCircle -> R.string.token_finding_mentions_circle
    TokenFinding.CanMint -> R.string.token_finding_can_mint
    TokenFinding.CanBlockAddresses -> R.string.token_finding_can_block
    TokenFinding.CanPause -> R.string.token_finding_can_pause
    TokenFinding.CanChangeFees -> R.string.token_finding_can_change_fees
    TokenFinding.Upgradeable -> R.string.token_finding_upgradeable
    TokenFinding.HasOwner -> R.string.token_finding_has_owner
    TokenFinding.HiddenCode -> R.string.token_finding_hidden_code
    TokenFinding.CheckIncomplete -> R.string.token_finding_check_incomplete
    TokenFinding.SourceNotPublished -> R.string.token_finding_source_not_published
    TokenFinding.TransferUnchecked -> R.string.token_finding_transfer_unchecked
}

/** Icon and tint of one finding. For Circle's own token its powers are facts, not warnings: all neutral. */
@Composable
fun findingStyle(finding: TokenFinding, official: Boolean): Pair<Int, Color> {
    val scheme = MaterialTheme.colorScheme
    if (official) return R.drawable.ic_info to scheme.onSurfaceVariant
    return when (finding.severity) {
        Severity.Danger -> R.drawable.ic_error to scheme.error
        Severity.Caution -> R.drawable.ic_warning to GalliumTheme.colors.warning
        Severity.Info -> R.drawable.ic_info to scheme.onSurfaceVariant
    }
}

/** One finding: a small coloured icon and the sentence. */
@Composable
fun TokenFindingLine(finding: TokenFinding, official: Boolean, modifier: Modifier = Modifier, tint: Color? = null) {
    val (icon, color) = findingStyle(finding, official)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(icon), contentDescription = null, tint = tint ?: color, modifier = Modifier.size(20.dp))
        Text(stringResource(finding.text()), style = MaterialTheme.typography.bodyMedium)
    }
}
