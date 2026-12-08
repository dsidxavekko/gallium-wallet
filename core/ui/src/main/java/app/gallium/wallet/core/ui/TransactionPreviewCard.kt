package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TokenReport
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TxEffect
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import java.math.BigInteger

/**
 * "What will happen" before signing: every effect in plain words, the fee, and the dry-run verdict.
 * Dangerous effects (unlimited permissions, control over all items) are shown in the error colour.
 * A tinted card (error-tinted when the dry run fails) so it stands apart from the details above it.
 * [showFee] is off where the screen already shows the fee.
 */
@Composable
fun TransactionPreviewCard(preview: TransactionPreview, owner: EvmAddress, modifier: Modifier = Modifier, showFee: Boolean = true) {
    val dryRun = preview.simulation.dryRun
    val failing = dryRun is DryRun.Fails
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (failing) scheme.errorContainer else scheme.secondaryContainer,
            contentColor = if (failing) scheme.onErrorContainer else scheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.preview_title), style = MaterialTheme.typography.titleMedium)
            preview.simulation.effects.forEach { effect ->
                val danger = (effect is TxEffect.GrantsAllowance && effect.unlimited) || (effect is TxEffect.GrantsAllItems && effect.approved)
                Row {
                    Text("•  ", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        effectText(effect, preview, owner),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (danger) scheme.error else Color.Unspecified,
                        fontWeight = if (danger) FontWeight.SemiBold else null,
                    )
                }
            }
            // Tokens that aren't Circle's: say what the check found, worst finding first.
            preview.risks.values.filter { it.verdict == TokenReport.Verdict.Danger || it.verdict == TokenReport.Verdict.Caution }.forEach { report ->
                val danger = report.verdict == TokenReport.Verdict.Danger
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        painterResource(if (danger) R.drawable.ic_error else R.drawable.ic_warning),
                        contentDescription = null,
                        tint = if (danger) scheme.error else GalliumTheme.colors.warning,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            stringResource(R.string.token_in_transaction, report.symbol ?: stringResource(R.string.preview_unknown_token), verdictTitle(report)),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (danger) scheme.error else Color.Unspecified,
                        )
                        report.findings.firstOrNull()?.let { Text(stringResource(it.text()), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            if (showFee) {
                Text(
                    stringResource(R.string.preview_fee, feeText(preview.fee, preview.maxFee)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failing) Color.Unspecified else scheme.onSecondaryContainer.copy(alpha = 0.8f),
                )
            }
            val (icon, tint) = when (dryRun) {
                DryRun.Succeeds -> R.drawable.ic_check_circle to GalliumTheme.colors.success
                is DryRun.Fails -> R.drawable.ic_error to scheme.error
                DryRun.Unchecked -> R.drawable.ic_info to scheme.onSecondaryContainer
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Text(
                    text = when (dryRun) {
                        DryRun.Succeeds -> stringResource(R.string.preview_ok)
                        is DryRun.Fails -> dryRun.reason?.let { stringResource(R.string.preview_fails_reason, it.take(MAX_REASON)) }
                            ?: stringResource(R.string.preview_fails)
                        DryRun.Unchecked -> stringResource(R.string.preview_unchecked)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failing) Color.Unspecified else tint,
                )
            }
        }
    }
}

private const val MAX_REASON = 120

@Composable
private fun effectText(effect: TxEffect, preview: TransactionPreview, owner: EvmAddress): String {
    @Composable
    fun who(address: EvmAddress) =
        if (address == owner) stringResource(R.string.preview_your_wallet) else preview.names[address] ?: shortAddress(address)

    @Composable
    fun symbol(token: EvmAddress) = preview.tokens[token]?.symbol ?: stringResource(R.string.preview_unknown_token)

    @Composable
    fun amount(token: EvmAddress, units: BigInteger): String {
        val decimals = preview.tokens[token]?.decimals
        // Circle's own tokens in their money ("€25.00"); anything else as "12.5 SYMBOL".
        val asset = preview.assets[token]
        return if (asset != null && decimals != null) AssetFormat.amount(asset, TokenAmount(units, decimals)) else tokenAmount(units, decimals, symbol(token))
    }

    return when (effect) {
        is TxEffect.SendsUsdc -> stringResource(R.string.preview_sends_usdc, DollarFormat.amount(effect.amount), who(effect.to))
        is TxEffect.SendsToken -> stringResource(R.string.preview_sends_token, amount(effect.token, effect.amount), who(effect.to))
        is TxEffect.MovesTokenFrom -> stringResource(R.string.preview_moves_token, amount(effect.token, effect.amount), who(effect.from), who(effect.to))
        is TxEffect.GrantsAllowance -> if (effect.unlimited) {
            stringResource(R.string.preview_grants_unlimited, who(effect.spender), symbol(effect.token))
        } else {
            stringResource(R.string.preview_grants, who(effect.spender), amount(effect.token, effect.amount))
        }
        is TxEffect.RevokesAllowance -> stringResource(R.string.preview_revokes, who(effect.spender), symbol(effect.token))
        is TxEffect.GrantsAllItems -> stringResource(
            if (effect.approved) R.string.preview_grants_all_items else R.string.preview_removes_all_items,
            who(effect.operator),
            who(effect.contract),
        )
        is TxEffect.CallsUnknownFunction -> stringResource(R.string.preview_unknown_call, who(effect.contract))
    }
}

/** "12.5 USDC"; with unknown decimals the raw integer is shown rather than a guess. */
fun tokenAmount(units: BigInteger, decimals: Int?, symbol: String): String {
    if (decimals == null) return "$units $symbol"
    val value = TokenAmount(units, decimals).toBigDecimal().stripTrailingZeros().toPlainString()
    return "$value $symbol"
}

/** "0x7099…79C8". */
fun shortAddress(address: EvmAddress): String = address.checksummed.take(6) + "…" + address.checksummed.takeLast(4)
