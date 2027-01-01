package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.motion.SharedKeys
import app.gallium.wallet.core.ui.motion.sharedElementWith
import app.gallium.wallet.core.ui.motion.sharedTextWith
import app.gallium.wallet.core.ui.theme.GalliumTheme
import java.math.RoundingMode

/**
 * One history line on a [ListGroup] tile: icon, "Sent to Anna", date, and the amount (+ green for money in, red "Failed").
 * [timeOnly] drops the day where a day header above already says it.
 */
@Composable
fun ActivityRow(
    activity: Activity,
    names: Map<EvmAddress, String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    timeOnly: Boolean = false,
    /** The entry comes from an address that imitates one the person knows: it says so instead of the date. */
    lookAlike: Boolean = false,
) {
    val (amount, color) = activityAmount(activity)
    GroupedItem(
        // Icon, title and amount fly into the details screen's header when the row is opened.
        leading = { ActivityIcon(activity, Modifier.sharedElementWith(SharedKeys.activityIcon(activity.id))) },
        headline = {
            Text(
                activityTitle(activity, names),
                // Several lines: who it was must stay readable next to a long amount or with a large font.
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedTextWith(SharedKeys.activityTitle(activity.id)),
            )
        },
        supporting = {
            val unknown = activityMoney(activity)?.let { it.asset == null } == true
            Text(
                when {
                    lookAlike -> stringResource(R.string.activity_look_alike)
                    unknown -> stringResource(R.string.activity_unknown_token)
                    timeOnly -> activityTime(activity.timestamp)
                    else -> activityDate(activity.timestamp)
                },
                color = if (unknown || lookAlike) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailing = amount?.let {
            {
                Text(
                    it,
                    style = MaterialTheme.typography.titleMedium,
                    color = color ?: Color.Unspecified,
                    modifier = Modifier.sharedTextWith(SharedKeys.activityAmount(activity.id)),
                )
            }
        },
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
fun ActivityIcon(activity: Activity, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val success = GalliumTheme.colors
    val (icon, colors) = when {
        activity.failed -> R.drawable.ic_error to (scheme.errorContainer to scheme.onErrorContainer)
        else -> when (activity.kind) {
            is Activity.Kind.Received -> R.drawable.ic_arrow_downward to (success.successContainer to success.onSuccessContainer)
            is Activity.Kind.Sent -> R.drawable.ic_arrow_upward to (scheme.secondaryContainer to scheme.onSecondaryContainer)
            is Activity.Kind.Taken -> R.drawable.ic_arrow_upward to (scheme.errorContainer to scheme.onErrorContainer)
            is Activity.Kind.Approved -> R.drawable.ic_key to (scheme.tertiaryContainer to scheme.onTertiaryContainer)
            is Activity.Kind.Revoked -> R.drawable.ic_remove_circle to (scheme.surfaceContainerHighest to scheme.onSurfaceVariant)
            is Activity.Kind.Called, is Activity.Kind.Created -> R.drawable.ic_code to (scheme.surfaceContainerHighest to scheme.onSurfaceVariant)
        }
    }
    Surface(modifier.size(40.dp), shape = CircleShape, color = colors.first, contentColor = colors.second) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

/** Word joiners around the dots: a short address moves to the next line whole, never as "0x8626…" and "33C9". */
private fun unbroken(address: String): String = address.replace("…", "\u2060…\u2060")

/** "Sent to Anna", "Received from 0x15d3…6A65", "Gave permission to XyloRouter". Contact names first, then explorer names. */
@Composable
fun activityTitle(activity: Activity, names: Map<EvmAddress, String>): String {
    val who = if (activity.fromCircle) "Circle" else names[activity.counterparty] ?: unbroken(shortAddress(activity.counterparty))
    return when (activity.kind) {
        is Activity.Kind.Sent -> stringResource(R.string.activity_sent_to, who)
        is Activity.Kind.Received -> stringResource(R.string.activity_received_from, who)
        is Activity.Kind.Taken -> stringResource(R.string.activity_taken, who)
        is Activity.Kind.Approved -> stringResource(R.string.activity_approved, who)
        is Activity.Kind.Revoked -> stringResource(R.string.activity_revoked, who)
        is Activity.Kind.Called -> stringResource(R.string.activity_called, who)
        is Activity.Kind.Created -> stringResource(R.string.activity_created)
    }
}

/** The amount column and its colour: "+$50.00" in green, "−€1.00", "ALL USDC" in red, "Failed" in red. */
@Composable
fun activityAmount(activity: Activity): Pair<String?, Color?> {
    if (activity.failed) return stringResource(R.string.activity_failed) to MaterialTheme.colorScheme.error
    return when (val kind = activity.kind) {
        is Activity.Kind.Received -> "\u200E+" + moneyText(kind.money) to (if (kind.money.asset != null) GalliumTheme.colors.success else null)
        is Activity.Kind.Sent -> "\u200E−" + moneyText(kind.money) to null
        is Activity.Kind.Taken -> "\u200E−" + moneyText(kind.money) to MaterialTheme.colorScheme.error
        is Activity.Kind.Approved -> if (kind.unlimited) {
            stringResource(R.string.activity_all, kind.token.symbol ?: "?") to MaterialTheme.colorScheme.error
        } else {
            moneyText(kind.token) to null
        }
        is Activity.Kind.Revoked -> (kind.token.symbol ?: "") to null
        is Activity.Kind.Called -> kind.money?.let { "\u200E−" + moneyText(it) } to null
        is Activity.Kind.Created -> kind.money?.let { "\u200E−" + moneyText(it) } to null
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
    is Activity.Kind.Taken -> kind.money
    is Activity.Kind.Received -> kind.money
    is Activity.Kind.Approved -> kind.token
    is Activity.Kind.Revoked -> kind.token
    is Activity.Kind.Called -> kind.money
    is Activity.Kind.Created -> kind.money
}

