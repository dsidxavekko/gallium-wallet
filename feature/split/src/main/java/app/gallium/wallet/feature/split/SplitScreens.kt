package app.gallium.wallet.feature.split

import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.SharePaid
import app.gallium.wallet.core.data.SplitBill
import app.gallium.wallet.core.ui.AssetIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.activityDate
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.qr.QrCode
import app.gallium.wallet.core.ui.qr.QrMatrix
import app.gallium.wallet.core.ui.theme.GalliumTheme

// --- List of bills ---

/** Receive → Split a bill. */
@Composable
fun SplitListRoute(
    onBack: () -> Unit,
    onNew: () -> Unit,
    onBill: (String) -> Unit,
    viewModel: SplitListViewModel = hiltViewModel(),
) {
    val bills by viewModel.bills.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.check()
        onPauseOrDispose { }
    }
    SplitListScreen(bills, onBack, onNew, onBill)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SplitListScreen(bills: List<BillView>?, onBack: () -> Unit, onNew: () -> Unit, onBill: (String) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.split_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        if (bills == null) return@Scaffold
        StepLayout(
            modifier = Modifier.padding(padding),
            bottom = { BigButton(stringResource(R.string.split_new), onNew) },
        ) {
            if (bills.isEmpty()) {
                Text(stringResource(R.string.split_empty), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.split_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@StepLayout
            }
            val cascade = rememberCascade()
            ListGroup {
                bills.forEachIndexed { index, view ->
                    val bill = view.bill
                    GroupedItem(
                        modifier = Modifier.cascade(cascade, index),
                        leading = { AssetIcon(bill.asset) },
                        headline = { Text(listOfNotNull(bill.title, AssetFormat.amount(bill.asset, bill.total)).joinToString(" · ")) },
                        overline = { Text(activityDate(bill.createdAt / 1_000)) },
                        supporting = { Text(view.people.joinToString { it.name }, maxLines = 1) },
                        trailing = {
                            if (bill.settled) {
                                Text(stringResource(R.string.split_row_all_paid), color = GalliumTheme.colors.success)
                            } else {
                                Text(stringResource(R.string.split_row_paid, bill.paidCount, bill.shares.size))
                            }
                        },
                        onClick = { onBill(bill.id) },
                    )
                }
            }
        }
    }
}

// --- One bill ---

@Composable
fun SplitBillRoute(onBack: () -> Unit, viewModel: SplitBillViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    LifecycleResumeEffect(Unit) {
        viewModel.check()
        onPauseOrDispose { }
    }
    SplitBillScreen(
        state = state,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onMarkPaid = viewModel::markPaid,
        onSendOne = { person -> messageFor(resources, state, person)?.let { shareText(context, it) } },
        onSendAll = { messageForAll(resources, state)?.let { shareText(context, it) } },
        onDelete = {
            viewModel.delete()
            onBack()
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SplitBillScreen(
    state: SplitBillUiState,
    onBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onMarkPaid: (EvmAddress, Boolean) -> Unit = { _, _ -> },
    onSendOne: (BillPerson) -> Unit = {},
    onSendAll: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val view = state.bill
    // The row may change (a payment arrives) while its dialog is open: always show the latest.
    val open = view?.people?.firstOrNull { it.share.person.checksummed == chosen }
    if (view != null && open != null) {
        PersonDialog(
            person = open,
            amount = AssetFormat.amount(view.bill.asset, open.share.amount),
            onSend = { onSendOne(open) },
            onMarkPaid = { paid ->
                chosen = null
                onMarkPaid(open.share.person, paid)
            },
            onDismiss = { chosen = null },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.split_delete_title)) },
            text = { Text(stringResource(R.string.split_delete_text)) },
            confirmButton = {
                TextButton(onClick = { deleting = false; onDelete() }) {
                    Text(stringResource(R.string.split_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.split_cancel)) } },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(view?.bill?.title ?: stringResource(R.string.split_bill_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        when {
            !state.loaded -> Unit
            view == null -> Text(
                stringResource(R.string.split_gone),
                modifier = Modifier.padding(padding).padding(24.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            else -> PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                BillContent(view, state.automatic, onPerson = { chosen = it.share.person.checksummed }, onSendAll, onDelete = { deleting = true })
            }
        }
    }
}

@Composable
private fun BillContent(
    view: BillView,
    automatic: Boolean,
    onPerson: (BillPerson) -> Unit,
    onSendAll: () -> Unit,
    onDelete: () -> Unit,
) {
    val bill = view.bill
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(AssetFormat.amount(bill.asset, bill.total), style = MaterialTheme.typography.displaySmall)
            Text(
                stringResource(R.string.split_bill_date, activityDate(bill.createdAt / 1_000)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { paidProgress(bill) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                color = GalliumTheme.colors.success,
                drawStopIndicator = {},
            )
            Text(
                if (bill.settled) {
                    stringResource(R.string.split_row_all_paid)
                } else {
                    stringResource(R.string.split_row_paid, bill.paidCount, bill.shares.size)
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (bill.settled) GalliumTheme.colors.success else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (!automatic) {
            Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    painterResource(CoreUiR.drawable.ic_info),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(R.string.split_bill_manual_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column {
            SectionHeader(stringResource(R.string.split_friends))
            ListGroup {
                view.people.forEach { person ->
                    GroupedItem(
                        leading = { ContactAvatar(person.name) },
                        headline = { Text(person.name) },
                        supporting = {
                            when (person.share.paid) {
                                null -> Text(stringResource(R.string.split_status_waiting))
                                SharePaid.ByHand -> Text(stringResource(R.string.split_status_paid_by_hand), color = GalliumTheme.colors.success)
                                is SharePaid.Transfer -> Text(stringResource(R.string.split_status_paid), color = GalliumTheme.colors.success)
                            }
                        },
                        trailing = {
                            Text(AssetFormat.amount(bill.asset, person.share.amount), style = MaterialTheme.typography.titleMedium)
                        },
                        onClick = { onPerson(person) },
                    )
                }
            }
        }
        if (!view.mine.isZero) {
            ListGroup {
                DetailRows {
                    DetailRow(stringResource(R.string.split_my_part), { Text(AssetFormat.amount(bill.asset, view.mine)) })
                }
            }
        }
        if (!bill.settled) BigButton(stringResource(R.string.split_send_all), onSendAll)
        TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.split_delete), color = MaterialTheme.colorScheme.error)
        }
    }
}

/** One friend's request: a code to scan on the spot, a message to send, and a tick for money that came another way. */
@Composable
private fun PersonDialog(
    person: BillPerson,
    amount: String,
    onSend: () -> Unit,
    onMarkPaid: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val paid = person.share.paid
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.split_person_title, person.name, amount)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (paid) {
                    null -> {
                        val qr = remember(person.link) { QrMatrix.encode(person.link) }
                        QrCode(qr, stringResource(R.string.split_person_qr_description), Modifier.widthIn(max = 220.dp).fillMaxWidth())
                        Text(stringResource(R.string.split_person_qr_hint, person.name), textAlign = TextAlign.Center)
                        FilledTonalButton(onClick = onSend, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.split_person_send))
                        }
                    }
                    SharePaid.ByHand -> Text(stringResource(R.string.split_person_paid_by_hand))
                    is SharePaid.Transfer -> Text(stringResource(R.string.split_person_paid_seen))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.split_close)) } },
        dismissButton = {
            when (paid) {
                null -> TextButton(onClick = { onMarkPaid(true) }) { Text(stringResource(R.string.split_person_mark_paid)) }
                SharePaid.ByHand -> TextButton(onClick = { onMarkPaid(false) }) { Text(stringResource(R.string.split_person_mark_unpaid)) }
                // A payment the wallet saw itself stays: unticking it would only match the same transfer again.
                // A match can be wrong (the same amount for something else); the payment isn't matched again after this.
                is SharePaid.Transfer -> TextButton(onClick = { onMarkPaid(false) }) { Text(stringResource(R.string.split_person_mark_unpaid)) }
            }
        },
    )
}

// --- Messages ---

/** "Hi Anna! Your part of our bill is $10.00…" with the address and the payment link. */
internal fun messageFor(resources: Resources, state: SplitBillUiState, person: BillPerson): String? {
    val bill = state.bill?.bill ?: return null
    val me = state.myAddress ?: return null
    return titleLine(bill) + resources.getString(
        R.string.split_message_one,
        person.name, AssetFormat.amount(bill.asset, person.share.amount), state.networkName, me.checksummed, person.link,
    )
}

/** One message for a group chat: everyone who hasn't paid yet, each with their own link. */
internal fun messageForAll(resources: Resources, state: SplitBillUiState): String? {
    val view = state.bill ?: return null
    val me = state.myAddress ?: return null
    val waiting = view.people.filter { it.share.paid == null }
    if (waiting.isEmpty()) return null
    return buildString {
        append(titleLine(view.bill))
        append(resources.getString(R.string.split_message_all_header, AssetFormat.amount(view.bill.asset, view.bill.total), state.networkName))
        for (person in waiting) {
            append("\n\n")
            append(resources.getString(R.string.split_message_all_person, person.name, AssetFormat.amount(view.bill.asset, person.share.amount), person.link))
        }
        append("\n\n")
        append(resources.getString(R.string.split_message_all_footer, me.checksummed))
    }
}

/** "Pizza" on a line of its own above the message, if the bill has a name. */
private fun titleLine(bill: SplitBill): String = bill.title?.let { "$it\n" }.orEmpty()

/** Share of the friends who paid, 0 to 1. A bill without shares (only from a damaged file) counts as done, not NaN. */
internal fun paidProgress(bill: SplitBill): Float =
    if (bill.shares.isEmpty()) 1f else bill.paidCount.toFloat() / bill.shares.size

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(ClipDescription.MIMETYPE_TEXT_PLAIN)
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}
