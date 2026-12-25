package app.gallium.wallet.feature.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.ui.AssetIcon
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.activityDate
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.shortAddress

/** Settings → Scheduled transfers. "Send now" opens the ordinary Send with this transfer filled in. */
@Composable
fun ScheduledRoute(
    onBack: () -> Unit,
    onSendNow: (id: String) -> Unit,
    viewModel: ScheduledViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    // "Due" turns on by itself while the list is open.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Wakes when the next transfer falls due (at most every 30 s), so "Due" is not up to half a minute late.
    LaunchedEffect(items) {
        while (isActive) {
            delay(ScheduledTick.untilNext(now, items.orEmpty().map { it.transfer.at }))
            now = System.currentTimeMillis()
        }
    }
    ScheduledScreen(items, nowMillis = now, onBack = onBack, onSendNow = onSendNow, onCancel = viewModel::cancel, onSkip = viewModel::skip)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduledScreen(
    items: List<ScheduledItem>?,
    nowMillis: Long,
    onBack: () -> Unit,
    onSendNow: (String) -> Unit,
    onCancel: (String) -> Unit,
    onSkip: (String) -> Unit = {},
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    // The row may disappear (cancelled or sent) while its dialog is open.
    val open = items?.firstOrNull { it.transfer.id == chosen }
    if (open != null) {
        ScheduledDialog(
            item = open,
            onSendNow = {
                chosen = null
                onSendNow(open.transfer.id)
            },
            onCancelTransfer = {
                chosen = null
                onCancel(open.transfer.id)
            },
            onSkip = {
                chosen = null
                onSkip(open.transfer.id)
            },
            onDismiss = { chosen = null },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scheduled_list_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        when {
            items == null -> Unit
            items.isEmpty() -> Column(
                Modifier.padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.scheduled_empty), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.scheduled_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            ) {
                item {
                    val cascade = rememberCascade()
                    ListGroup {
                        items.forEachIndexed { index, item ->
                            val t = item.transfer
                            GroupedItem(
                                modifier = Modifier.cascade(cascade, index),
                                leading = { item.name?.let { ContactAvatar(it) } ?: AssetIcon(t.asset) },
                                headline = { Text(stringResource(R.string.scheduled_what, AssetFormat.amount(t.asset, t.amount), item.name ?: shortAddress(t.to))) },
                                supporting = {
                                    Column {
                                        Text(
                                            if (t.at <= nowMillis) {
                                                stringResource(R.string.scheduled_due, activityDate(t.at / 1_000))
                                            } else {
                                                activityDate(t.at / 1_000)
                                            },
                                        )
                                        t.repeat?.let { Text(repeatText(it)) }
                                    }
                                },
                                onClick = { chosen = t.id },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduledDialog(
    item: ScheduledItem,
    onSendNow: () -> Unit,
    onCancelTransfer: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = item.transfer
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scheduled_what, AssetFormat.amount(t.asset, t.amount), item.name ?: shortAddress(t.to))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(activityDate(t.at / 1_000))
                t.repeat?.let {
                    Text(repeatText(it))
                    // Paid another way, or not needed this time: the next one still comes.
                    OutlinedButton(onClick = onSkip) { Text(stringResource(R.string.scheduled_skip)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSendNow) { Text(stringResource(R.string.scheduled_send_now)) } },
        dismissButton = {
            TextButton(onClick = onCancelTransfer) {
                Text(stringResource(R.string.scheduled_cancel_transfer), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

/** When the "Due" labels of the scheduled list need to be looked at again. */
internal object ScheduledTick {
    const val MAX_MILLIS = 30_000L

    /** Milliseconds from [now] to the next due time in [dueTimes] that is still ahead, capped at [MAX_MILLIS]. */
    fun untilNext(now: Long, dueTimes: List<Long>): Long {
        val next = dueTimes.filter { it > now }.minOrNull() ?: return MAX_MILLIS
        return (next - now).coerceIn(1, MAX_MILLIS)
    }
}
