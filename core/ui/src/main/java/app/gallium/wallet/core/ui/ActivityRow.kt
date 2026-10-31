package app.gallium.wallet.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import java.math.RoundingMode
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** One history line: icon, "Sent to Anna", date, and the amount (+ green for money in, red "Failed"). */
@Composable
fun ActivityRow(activity: Activity, names: Map<EvmAddress, String>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (amount, color) = activityAmount(activity)
    ListItem(
        leadingContent = { ActivityIcon(activity) },
        headlineContent = { Text(activityTitle(activity, names), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val unknown = activityMoney(activity)?.let { it.asset == null } == true
            Text(
                if (unknown) stringResource(R.string.activity_unknown_token) else activityDate(activity.timestamp),
                color = if (unknown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = amount?.let { { Text(it, style = MaterialTheme.typography.titleMedium, color = color ?: Color.Unspecified) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
    )
}

@Composable
fun ActivityIcon(activity: Activity) {
    val (icon, background) = when (activity.kind) {
        is Activity.Kind.Received -> R.drawable.ic_arrow_downward to GalliumTheme.colors.successContainer
        is Activity.Kind.Sent -> R.drawable.ic_arrow_upward to MaterialTheme.colorScheme.secondaryContainer
        is Activity.Kind.Approved -> R.drawable.ic_key to MaterialTheme.colorScheme.tertiaryContainer
        is Activity.Kind.Revoked -> R.drawable.ic_remove_circle to MaterialTheme.colorScheme.surfaceContainerHighest
        is Activity.Kind.Called -> R.drawable.ic_code to MaterialTheme.colorScheme.surfaceContainerHighest
    }
    Surface(Modifier.size(40.dp), shape = CircleShape, color = if (activity.failed) MaterialTheme.colorScheme.errorContainer else background) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(if (activity.failed) R.drawable.ic_error else icon), contentDescription = null, modifier = Modifier.padding(8.dp))
        }
    }
}

/** "Sent to Anna", "Received from 0x15d3…6A65", "Gave permission to XyloRouter". Contact names first, then explorer names. */
@Composable
fun activityTitle(activity: Activity, names: Map<EvmAddress, String>): String {
    val who = names[activity.counterparty] ?: shortAddress(activity.counterparty)
    return when (activity.kind) {
        is Activity.Kind.Sent -> stringResource(R.string.activity_sent_to, who)
        is Activity.Kind.Received -> stringResource(R.string.activity_received_from, who)
        is Activity.Kind.Approved -> stringResource(R.string.activity_approved, who)
        is Activity.Kind.Revoked -> stringResource(R.string.activity_revoked, who)
        is Activity.Kind.Called -> stringResource(R.string.activity_called, who)
    }
}

/** The amount column and its colour: "+$50.00" in green, "−€1.00", "ALL USDC" in red, "Failed" in red. */
@Composable
fun activityAmount(activity: Activity): Pair<String?, Color?> {
    if (activity.failed) return stringResource(R.string.activity_failed) to MaterialTheme.colorScheme.error
    return when (val kind = activity.kind) {
        is Activity.Kind.Received -> "+" + moneyText(kind.money) to (if (kind.money.asset != null) GalliumTheme.colors.success else null)
        is Activity.Kind.Sent -> "−" + moneyText(kind.money) to null
        is Activity.Kind.Approved -> if (kind.unlimited) {
            stringResource(R.string.activity_all, kind.token.symbol ?: "?") to MaterialTheme.colorScheme.error
        } else {
            moneyText(kind.token) to null
        }
        is Activity.Kind.Revoked -> (kind.token.symbol ?: "") to null
        is Activity.Kind.Called -> null to null
    }
}

/** Circle's money in its own format; any other token as "12.5 SYMBOL" (never "$", whatever it calls itself). */
fun moneyText(money: Money): String {
    val amount = money.amount ?: return money.symbol ?: "?"
    val asset = money.asset
    if (asset != null) return AssetFormat.amount(asset, amount)
    val plain = amount.toBigDecimal().setScale(minOf(amount.decimals, 6), RoundingMode.DOWN).stripTrailingZeros().toPlainString()
    return "$plain ${money.symbol ?: "?"}"
}

fun activityMoney(activity: Activity): Money? = when (val kind = activity.kind) {
    is Activity.Kind.Sent -> kind.money
    is Activity.Kind.Received -> kind.money
    is Activity.Kind.Approved -> kind.token
    is Activity.Kind.Revoked -> kind.token
    is Activity.Kind.Called -> null
}

/** "Oct 31, 2026, 10:55 AM" in the phone's time zone. English-only UI in v1. */
fun activityDate(unixSeconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.US).format(Date(unixSeconds * 1000))
