package app.gallium.wallet.feature.history

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.FeeSummary
import app.gallium.wallet.core.chain.ReportReason
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.ui.ActivityDates
import app.gallium.wallet.core.ui.ActivityIcon
import app.gallium.wallet.core.ui.ActivityRow
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.LookAlikeCard
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.LocalClock
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.SkeletonRow
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.activityAmount
import app.gallium.wallet.core.ui.activityDate
import app.gallium.wallet.core.ui.activityMoney
import app.gallium.wallet.core.ui.activityTitle
import app.gallium.wallet.core.ui.dayLabel
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.receipt.Receipt
import app.gallium.wallet.core.ui.receipt.ReceiptDialog
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.motion.SharedKeys
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.motion.sharedElementWith
import app.gallium.wallet.core.ui.motion.sharedTextWith
import app.gallium.wallet.core.ui.theme.GalliumTheme

// --- List ---

@Composable
fun HistoryRoute(onActivity: (String) -> Unit, onBack: (() -> Unit)? = null, viewModel: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val manual by viewModel.manualRefresh.collectAsStateWithLifecycle()
    val export by viewModel.export.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.applicationContext.contentResolver
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            viewModel.exportTo { bytes -> checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) } }
        }
    }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HistoryScreen(
        state, refreshing = manual, onRefresh = viewModel::pullToRefresh, onBack = onBack, onActivity = onActivity,
        onOlder = viewModel::loadOlder,
        export = export,
        onExport = {
            try {
                pickFile.launch("gallium-history.csv")
            } catch (_: ActivityNotFoundException) {
                // No app to pick a place with: nothing to do.
            }
        },
        onExportClosed = viewModel::closeExport,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    state: HistoryUiState,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    /** Null when History is a tab of its own: nothing to go back to. */
    onBack: (() -> Unit)?,
    onActivity: (String) -> Unit,
    onOlder: () -> Unit = {},
    export: ExportState = ExportState.None,
    onExport: () -> Unit = {},
    onExportClosed: () -> Unit = {},
    /** For screenshots: the search field already open, with this in it. */
    initialFilter: HistoryFilter? = null,
) {
    var searching by rememberSaveable { mutableStateOf(initialFilter != null) }
    var query by rememberSaveable { mutableStateOf(initialFilter?.query.orEmpty()) }
    var direction by rememberSaveable { mutableStateOf(initialFilter?.direction ?: HistoryFilter.Direction.All) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val filter = if (searching) HistoryFilter(query, direction) else HistoryFilter()
    val closeSearch = {
        searching = false
        query = ""
        direction = HistoryFilter.Direction.All
    }
    BackHandler(enabled = searching, onBack = closeSearch)
    if (asking) ExportDialog(onConfirm = { asking = false; onExport() }, onDismiss = { asking = false })
    ExportResult(export, onExportClosed)
    val searchable = !state.items.isNullOrEmpty()
    Scaffold(
        topBar = {
            BackBar(stringResource(R.string.history_title), onBack) {
                if (searchable) {
                    IconButton(onClick = { if (searching) closeSearch() else searching = true }) {
                        Icon(
                            painterResource(CoreUiR.drawable.ic_search),
                            stringResource(if (searching) R.string.history_search_close else R.string.history_search),
                            tint = if (searching) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            val items = state.items
            when {
                // First load: placeholder rows where the list will be.
                items == null && state.problem == null -> Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    ListGroup { repeat(LOADING_ROWS) { SkeletonRow() } }
                }
                items.isNullOrEmpty() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp)) {
                    state.problem?.let { problem -> item { ProblemText(problem) } }
                    item {
                        Text(
                            stringResource(if (state.unavailable) R.string.history_unavailable else R.string.history_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    // Newest first, one tile group per day under a "Today" / "Yesterday" / "Oct 29" header.
                    val clock = LocalClock.current
                    val shown = remember(items, state.names, filter) { filter.apply(items, state.names) }
                    val days = remember(shown, clock) { shown.groupBy { ActivityDates.day(it.timestamp, clock) } }
                    val feeSummary = remember(items, clock) { FeeSummary.of(items, clock) }
                    // Rows cascade in once, in list order across the day groups.
                    val cascade = rememberCascade()
                    val position = remember(items) { items.withIndex().associate { (i, activity) -> activity.id to i } }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.problem?.let { problem -> item { ProblemText(problem, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
                        if (searching) {
                            item(key = "search") { SearchFields(query, { query = it }, direction, { direction = it }) }
                        }
                        // The sum is about the whole list, not about what was searched for.
                        feeSummary?.takeUnless { searching }?.let { summary ->
                            val truncated = when (state.older) {
                                ActivityState.Older.None -> false
                                ActivityState.Older.Unknown -> items.size >= ActivityRepository.CACHE_SIZE
                                else -> true
                            }
                            item(key = "fees") { FeeCard(summary, truncated, clock) }
                        }
                        if (shown.isEmpty()) {
                            item(key = "nothing") {
                                Text(
                                    stringResource(R.string.history_search_empty),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        days.forEach { (day, activities) ->
                            val first = position[activities.first().id] ?: 0
                            item(key = "day:$day") { SectionHeader(dayLabel(day), Modifier.animateItem().cascade(cascade, first)) }
                            // A very busy day comes in several groups: a group is drawn whole, even the part off the screen.
                            itemsIndexed(activities.chunked(GROUP_ROWS), key = { index, _ -> "group:$day:$index" }) { _, rows ->
                                ListGroup(Modifier.animateItem()) {
                                    rows.forEach { activity ->
                                        ActivityRow(
                                            activity,
                                            state.names,
                                            onClick = { onActivity(activity.id) },
                                            timeOnly = true,
                                            lookAlike = activity.id in state.lookAlikes,
                                            modifier = Modifier.cascade(cascade, position[activity.id] ?: 0),
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "end") { ListEnd(state.older, onOlder, onExport = { asking = true }, exporting = export == ExportState.Working) }
                    }
                }
            }
        }
    }
}

/** Words to look for, and which way the money went. */
@Composable
private fun SearchFields(
    query: String,
    onQuery: (String) -> Unit,
    direction: HistoryFilter.Direction,
    onDirection: (HistoryFilter.Direction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.history_search_hint)) },
            leadingIcon = { Icon(painterResource(CoreUiR.drawable.ic_search), contentDescription = null) },
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryFilter.Direction.entries.forEach { choice ->
                FilterChip(
                    selected = choice == direction,
                    onClick = { onDirection(choice) },
                    label = {
                        Text(
                            stringResource(
                                when (choice) {
                                    HistoryFilter.Direction.All -> R.string.history_filter_all
                                    HistoryFilter.Direction.Sent -> R.string.history_filter_sent
                                    HistoryFilter.Direction.Received -> R.string.history_filter_received
                                },
                            ),
                        )
                    },
                )
            }
        }
    }
}

/** Below the last entry: older ones, if there are any, and saving the history as a file. */
@Composable
private fun ListEnd(older: ActivityState.Older, onOlder: () -> Unit, onExport: () -> Unit, exporting: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (older == ActivityState.Older.Failed) {
            Text(
                stringResource(R.string.history_older_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        when (older) {
            ActivityState.Older.Unknown, ActivityState.Older.None -> Unit
            ActivityState.Older.Loading -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            ActivityState.Older.More, ActivityState.Older.Failed ->
                OutlinedButton(onClick = onOlder, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.history_older))
                }
        }
        TextButton(onClick = onExport, enabled = !exporting) {
            Text(stringResource(if (exporting) R.string.history_export_working else R.string.history_export))
        }
    }
}

/** Said before the file is made: outside the app nothing protects it. */
@Composable
private fun ExportDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_export)) },
        text = { Text(stringResource(R.string.history_export_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.history_export_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_report_cancel)) } },
    )
}

@Composable
private fun ExportResult(export: ExportState, onClose: () -> Unit) {
    val text = when (export) {
        ExportState.None, ExportState.Working -> return
        ExportState.Saved -> R.string.history_export_saved
        ExportState.SavedPart -> R.string.history_export_part
        ExportState.Failed -> R.string.history_export_failed
    }
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(stringResource(text)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.history_export_close)) } },
    )
}

/** What the wallet has paid in network fees: this month and since the oldest transaction in the list. */
@Composable
private fun FeeCard(summary: FeeSummary, truncated: Boolean, clock: java.time.Clock) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader(stringResource(R.string.history_fees_title))
        ListGroup {
            DetailRows {
                DetailRow(
                    label = stringResource(R.string.history_fees_month),
                    value = { Text(DollarFormat.fee(summary.thisMonth)) },
                    note = pluralStringResource(R.plurals.history_fees_count, summary.thisMonthCount, summary.thisMonthCount),
                )
                // Only worth a row of its own when older months add something to the first one.
                val since = summary.since
                if (summary.totalCount > summary.thisMonthCount && since != null) {
                    DetailRow(
                        label = stringResource(R.string.history_fees_total),
                        value = { Text(DollarFormat.fee(summary.total)) },
                        note = stringResource(
                            R.string.history_fees_total_note,
                            pluralStringResource(R.plurals.history_fees_count, summary.totalCount, summary.totalCount),
                            dayLabel(ActivityDates.day(since, clock)),
                        ),
                    )
                }
            }
        }
        Text(
            stringResource(if (truncated) R.string.history_fees_truncated else R.string.history_fees_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

/** Why the list may be out of date. */
@Composable
fun ProblemText(problem: ActivityState.Problem, modifier: Modifier = Modifier) {
    Text(
        stringResource(if (problem == ActivityState.Problem.Busy) R.string.history_busy else R.string.history_offline),
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val LOADING_ROWS = 5
private const val GROUP_ROWS = 25

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        actions = actions,
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                }
            }
        },
    )
}

// --- Details ---

@Composable
fun ActivityDetailsRoute(
    onBack: () -> Unit,
    onSendAgain: (Asset, EvmAddress) -> Unit,
    onCheckToken: (EvmAddress) -> Unit = {},
    onReopen: () -> Unit = onBack,
    viewModel: ActivityDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saveProblem by viewModel.saveProblem.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val activity = viewModel.activity
    if (activity == null) {
        // Not in memory (the process was ended while this screen was open): the history is read again, then the
        // screen opens afresh with it, or closes when the activity is gone.
        val lookup by viewModel.lookup.collectAsStateWithLifecycle()
        LaunchedEffect(lookup) {
            when (lookup) {
                DetailsLookup.Loading -> Unit
                DetailsLookup.Found -> onReopen()
                DetailsLookup.Gone -> onBack()
            }
        }
        return
    }
    val note by viewModel.note.collectAsStateWithLifecycle()
    val explanation by viewModel.explanation.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    val approvalState by approval.state.collectAsStateWithLifecycle()
    // Back from the PIN pad returns to the details, not out of them.
    BackHandler(enabled = approvalState is SigningApproval.State.Pin) { approval.cancel() }
    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.history_note_biometrics_title),
        cancelLabel = stringResource(R.string.history_note_biometrics_cancel),
        confirmPayment = false,
    )
    val readNote: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { authenticator.authenticate(it, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin) }
                ?: approval.startPin()
        } else {
            approval.startPin()
        }
    }
    (approvalState as? SigningApproval.State.Pin)?.let { pin ->
        PinApproval(
            title = stringResource(R.string.history_note_pin_title),
            entered = pin.entered,
            length = PinRules.LENGTH,
            wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
            lockedOut = pin.message is PinCheck.LockedOut,
            onDigit = approval::onDigit,
            onBackspace = approval::onBackspace,
        )
        return
    }
    ActivityDetailsScreen(
        note = note,
        onReadNote = readNote,
        onRevealNote = viewModel::revealNote,
        explanation = explanation,
        onExplain = viewModel::explain,
        report = report,
        onReport = viewModel::reportAddress,
        activity = activity,
        state = state,
        explorerUrl = viewModel.explorerUrl,
        onBack = onBack,
        onSaveContact = viewModel::saveContact,
        saveProblem = saveProblem,
        saved = saved,
        onDialogClosed = viewModel::clearSaveState,
        onSendAgain = onSendAgain,
        onCheckToken = onCheckToken,
        receipt = remember(state) { viewModel.receipt(state) },
    )
}

@Composable
internal fun ActivityDetailsScreen(
    activity: Activity,
    state: HistoryUiState,
    explorerUrl: String?,
    onBack: () -> Unit,
    onSaveContact: (String) -> Unit = {},
    saveProblem: SaveContact? = null,
    saved: Boolean = false,
    onDialogClosed: () -> Unit = {},
    onSendAgain: (Asset, EvmAddress) -> Unit = { _, _ -> },
    onCheckToken: (EvmAddress) -> Unit = {},
    note: NoteUi = NoteUi.None,
    onReadNote: () -> Unit = {},
    onRevealNote: () -> Unit = {},
    explanation: ExplainUi = ExplainUi.None,
    onExplain: () -> Unit = {},
    report: ReportUi = ReportUi.None,
    onReport: (ReportReason) -> Unit = {},
    /** For screenshots: the report dialog already open. */
    reportDialogOpen: Boolean = false,
    /** Null when there is nothing to make a receipt of. */
    receipt: Receipt? = null,
) {
    var sharing by rememberSaveable { mutableStateOf(false) }
    if (sharing && receipt != null) ReceiptDialog(receipt, onDismiss = { sharing = false })
    val lookAlike = state.lookAlikes[activity.id]
    val context = LocalContext.current
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming && !saved) {
        ContactNameDialog(
            address = activity.counterparty,
            error = when (saveProblem) {
                null, SaveContact.Saved -> null
                SaveContact.BadName -> stringResource(CoreUiR.string.contact_bad_name)
                is SaveContact.NameTaken -> stringResource(CoreUiR.string.contact_name_taken)
            },
            onSave = onSaveContact,
            onDismiss = { naming = false; onDialogClosed() },
        )
    }
    val kind = activity.kind
    val money = activityMoney(activity)
    // People only, and never whoever sent an unknown token: that's how look-alike scammers get into address books.
    val person = (kind is Activity.Kind.Sent || kind is Activity.Kind.Received) && money?.asset != null && !activity.fromCircle

    Scaffold(topBar = { BackBar(stringResource(R.string.history_details_title), onBack) }) { padding ->
        StepLayout(
            modifier = Modifier.padding(padding),
            bottom = {
                val asset = money?.asset
                if (kind is Activity.Kind.Sent && asset != null && !activity.failed && lookAlike == null) {
                    BigButton(stringResource(R.string.history_send_again), onClick = { onSendAgain(asset, kind.to) })
                }
                if (person && lookAlike == null && activity.counterparty !in state.contacts) {
                    OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(CoreUiR.string.contact_save_title))
                    }
                }
                if (receipt != null) {
                    OutlinedButton(onClick = { sharing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(CoreUiR.string.receipt_share))
                    }
                }
                explorerUrl?.let { url ->
                    TextButton(onClick = { openUrl(context, url) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.history_view_explorer))
                    }
                }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The row the person tapped flies up into this header (see ActivityRow).
                ActivityIcon(activity, Modifier.sharedElementWith(SharedKeys.activityIcon(activity.id)))
                Text(
                    activityTitle(activity, state.names),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.sharedTextWith(SharedKeys.activityTitle(activity.id)),
                )
                val (amount, color) = activityAmount(activity)
                amount?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.displaySmall,
                        color = color ?: MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.sharedTextWith(SharedKeys.activityAmount(activity.id)),
                    )
                }
            }
            // The bait of address poisoning: show both addresses with the different characters marked, and offer no way to reuse it.
            lookAlike?.let { LookAlikeCard(it) }
            if (kind is Activity.Kind.Taken) {
                Text(
                    stringResource(R.string.history_taken_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (money != null && money.asset == null) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(CoreUiR.drawable.ic_error), contentDescription = null)
                            Text(stringResource(R.string.history_unknown_token, money.symbol ?: "?"))
                        }
                        TextButton(onClick = { onCheckToken(money.token) }, modifier = Modifier.align(Alignment.End)) {
                            Text(stringResource(CoreUiR.string.token_check_action), color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
            val whoLabel = when (kind) {
                is Activity.Kind.Sent -> R.string.history_to
                is Activity.Kind.Received -> R.string.history_from
                is Activity.Kind.Taken -> R.string.history_to
                is Activity.Kind.Approved, is Activity.Kind.Revoked -> R.string.history_app
                is Activity.Kind.Called, is Activity.Kind.Created -> R.string.history_contract
            }
            val name = state.names[activity.counterparty]
            // A deployment that failed made no contract: there is no address to show.
            if (activity.counterparty != Activity.NO_CONTRACT) {
                ListGroup {
                    GroupedItem(
                        overline = { Text(stringResource(whoLabel)) },
                        headline = { Text(name ?: groupedAddress(activity.counterparty), fontFamily = if (name == null) FontFamily.Monospace else null) },
                        supporting = name?.let { { Text(groupedAddress(activity.counterparty), fontFamily = FontFamily.Monospace) } },
                        leading = name?.let { { ContactAvatar(it) } },
                    )
                }
            }
            ReportBlock(report, onReport, reportDialogOpen)
            NoteTile(note, onReadNote, onRevealNote)
            ExplainBlock(explanation, onExplain)
            // Short facts in one tile: label on the left, value on the right.
            ListGroup {
                DetailRows {
                    DetailRow(stringResource(R.string.history_date), { Text(activityDate(activity.timestamp)) })
                    activity.fee?.let { fee ->
                        DetailRow(stringResource(R.string.history_fee), { Text(DollarFormat.fee(fee)) }, explain = TermIds.NETWORK_FEE)
                    }
                    DetailRow(
                        stringResource(R.string.history_status),
                        {
                            Text(
                                stringResource(if (activity.failed) R.string.history_status_failed else R.string.history_status_done),
                                color = if (activity.failed) MaterialTheme.colorScheme.error else GalliumTheme.colors.success,
                            )
                        },
                    )
                }
            }
        }
    }
}

/**
 * The payment note, if there was one: the text, or a tap to open it (a received note is sealed until PIN or fingerprint).
 * A note with a link or an address is hidden until the person taps "Show anyway"; then it is shown as plain text with a
 * warning, never as a link.
 */
@Composable
private fun NoteTile(note: NoteUi, onRead: () -> Unit, onReveal: () -> Unit) {
    if (note == NoteUi.None) return
    val canReveal = (note as? NoteUi.Hidden)?.canReveal == true
    ListGroup {
        GroupedItem(
            overline = { Text(stringResource(R.string.history_note)) },
            headline = {
                Text(
                    when (note) {
                        is NoteUi.Text -> note.text
                        NoteUi.Locked -> stringResource(R.string.history_note_locked)
                        NoteUi.Unreadable -> stringResource(R.string.history_note_unreadable)
                        is NoteUi.Hidden -> stringResource(if (note.canReveal) R.string.history_note_hidden_risky else R.string.history_note_hidden)
                        NoteUi.NotKept -> stringResource(R.string.history_note_not_kept)
                        NoteUi.None -> ""
                    },
                )
            },
            supporting = when {
                canReveal -> {
                    { Text(stringResource(R.string.history_note_show_anyway), color = MaterialTheme.colorScheme.primary) }
                }
                note is NoteUi.Text && note.warned -> {
                    { Text(stringResource(R.string.history_note_warning), color = MaterialTheme.colorScheme.error) }
                }
                else -> null
            },
            leading = if (note == NoteUi.Locked) {
                { Icon(painterResource(CoreUiR.drawable.ic_lock), contentDescription = null) }
            } else {
                null
            },
            onClick = when {
                note == NoteUi.Locked -> onRead
                canReveal -> onReveal
                else -> null
            },
        )
    }
}

/**
 * "Explain this" for a contract call: a button (nothing goes to the server before the tap), then the server's
 * plain-words text with a caption that it is machine-written, or a failure line with a retry.
 */
@Composable
private fun ExplainBlock(explanation: ExplainUi, onExplain: () -> Unit) {
    when (explanation) {
        ExplainUi.None -> Unit
        ExplainUi.Offered -> OutlinedButton(onClick = onExplain, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(painterResource(CoreUiR.drawable.ic_lightbulb), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.history_explain), modifier = Modifier.padding(start = 8.dp))
        }
        ExplainUi.Loading -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                stringResource(R.string.history_explain_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ExplainUi.Explained -> Card(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(CoreUiR.drawable.ic_lightbulb), contentDescription = null)
                    Text(explanation.text, style = MaterialTheme.typography.bodyLarge)
                }
                Text(stringResource(R.string.history_explain_caption), style = MaterialTheme.typography.bodySmall)
            }
        }
        ExplainUi.Failed -> Row(
            Modifier.fillMaxWidth().padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.history_explain_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onExplain) { Text(stringResource(R.string.history_explain_retry)) }
        }
    }
}

/**
 * "Report this address" under the counterparty: a tap opens a dialog that says what is sent and asks why; only
 * "Report" there sends anything. Then a sending line, a thank-you, or a failure line with a retry (same reason).
 */
@Composable
private fun ReportBlock(report: ReportUi, onReport: (ReportReason) -> Unit, dialogOpen: Boolean) {
    var open by rememberSaveable { mutableStateOf(dialogOpen) }
    if (open && (report == ReportUi.Offered || report is ReportUi.Failed)) {
        ReportDialog(onReport = { open = false; onReport(it) }, onDismiss = { open = false })
    }
    when (report) {
        ReportUi.None -> Unit
        ReportUi.Offered -> TextButton(onClick = { open = true }, modifier = Modifier.padding(start = 4.dp)) {
            Icon(painterResource(CoreUiR.drawable.ic_warning), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.history_report), modifier = Modifier.padding(start = 8.dp))
        }
        ReportUi.Sending -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                stringResource(R.string.history_report_sending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ReportUi.Done -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(CoreUiR.drawable.ic_check_circle),
                contentDescription = null,
                tint = GalliumTheme.colors.success,
                modifier = Modifier.size(20.dp),
            )
            Text(
                stringResource(R.string.history_report_done),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ReportUi.Failed -> Row(
            Modifier.fillMaxWidth().padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.history_report_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onReport(report.reason) }) { Text(stringResource(R.string.history_explain_retry)) }
        }
    }
}

/** Why the person reports the address; "Report" stays off until a reason is chosen. */
@Composable
private fun ReportDialog(onReport: (ReportReason) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf<ReportReason?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_report_title)) },
        text = {
            Column {
                Text(stringResource(R.string.history_report_text))
                Column(Modifier.padding(top = 8.dp).selectableGroup()) {
                    ReportReason.entries.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = choice == reason, onClick = { reason = choice }, role = Role.RadioButton)
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == reason, onClick = null)
                            Text(stringResource(choice.label()), Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { reason?.let(onReport) }, enabled = reason != null) { Text(stringResource(R.string.history_report_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_report_cancel)) } },
    )
}

private fun ReportReason.label(): Int = when (this) {
    ReportReason.Scam -> R.string.history_report_scam
    ReportReason.LookAlike -> R.string.history_report_look_alike
    ReportReason.Impersonation -> R.string.history_report_impersonation
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
