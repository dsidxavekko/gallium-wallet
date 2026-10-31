package app.gallium.wallet.feature.history

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.ui.ActivityIcon
import app.gallium.wallet.core.ui.ActivityRow
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.activityAmount
import app.gallium.wallet.core.ui.activityDate
import app.gallium.wallet.core.ui.activityMoney
import app.gallium.wallet.core.ui.activityTitle
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.R as CoreUiR

// --- List ---

@Composable
fun HistoryRoute(onBack: () -> Unit, onActivity: (String) -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val manual by viewModel.manualRefresh.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HistoryScreen(state, refreshing = manual, onRefresh = viewModel::pullToRefresh, onBack = onBack, onActivity = onActivity)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    state: HistoryUiState,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onActivity: (String) -> Unit,
) {
    Scaffold(topBar = { BackBar(stringResource(R.string.history_title), onBack) }) { padding ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            val items = state.items
            when {
                items == null && state.problem == null -> Box { CircularProgressIndicator() }
                items.isNullOrEmpty() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp)) {
                    state.problem?.let { problem -> item { ProblemText(problem) } }
                    item {
                        Text(
                            stringResource(R.string.history_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                    state.problem?.let { problem -> item { ProblemText(problem, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
                    items(items, key = { "${it.hash}:${it.kind::class.simpleName}:${it.counterparty}" }) { activity ->
                        ActivityRow(activity, state.names, onClick = { onActivity(activity.hash) })
                    }
                }
            }
        }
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

@Composable
private fun Box(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
            }
        },
    )
}

// --- Details ---

@Composable
fun ActivityDetailsRoute(
    onBack: () -> Unit,
    onSendAgain: (Asset, EvmAddress) -> Unit,
    viewModel: ActivityDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saveProblem by viewModel.saveProblem.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val activity = viewModel.activity
    if (activity == null) {
        // The cache was cleared under us; nothing to show.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    ActivityDetailsScreen(
        activity = activity,
        state = state,
        explorerUrl = viewModel.explorerUrl,
        onBack = onBack,
        onSaveContact = viewModel::saveContact,
        saveProblem = saveProblem,
        saved = saved,
        onDialogClosed = viewModel::clearSaveState,
        onSendAgain = onSendAgain,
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
) {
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
    val person = (kind is Activity.Kind.Sent || kind is Activity.Kind.Received) && money?.asset != null

    Scaffold(topBar = { BackBar(stringResource(R.string.history_details_title), onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActivityIcon(activity)
                Text(activityTitle(activity, state.names), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                val (amount, color) = activityAmount(activity)
                amount?.let { Text(it, style = MaterialTheme.typography.headlineMedium, color = color ?: MaterialTheme.colorScheme.onSurface) }
            }
            if (money != null && money.asset == null) {
                OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        stringResource(R.string.history_unknown_token, money.symbol ?: "?"),
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val whoLabel = when (kind) {
                        is Activity.Kind.Sent -> R.string.history_to
                        is Activity.Kind.Received -> R.string.history_from
                        is Activity.Kind.Approved, is Activity.Kind.Revoked -> R.string.history_app
                        is Activity.Kind.Called -> R.string.history_contract
                    }
                    state.names[activity.counterparty]?.let { DetailRow(stringResource(whoLabel), it) }
                    DetailRow(
                        if (state.names[activity.counterparty] == null) stringResource(whoLabel) else stringResource(R.string.history_address),
                        groupedAddress(activity.counterparty),
                        monospace = true,
                    )
                    HorizontalDivider()
                    DetailRow(stringResource(R.string.history_date), activityDate(activity.timestamp))
                    activity.fee?.let { DetailRow(stringResource(R.string.history_fee), DollarFormat.fee(it)) }
                    DetailRow(
                        stringResource(R.string.history_status),
                        stringResource(if (activity.failed) R.string.history_status_failed else R.string.history_status_done),
                    )
                }
            }
            if (person && activity.counterparty !in state.contacts) {
                OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text(stringResource(CoreUiR.string.contact_save_title))
                }
            }
            val asset = money?.asset
            if (kind is Activity.Kind.Sent && asset != null && !activity.failed) {
                Button(onClick = { onSendAgain(asset, kind.to) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(stringResource(R.string.history_send_again), style = MaterialTheme.typography.titleMedium)
                }
            }
            explorerUrl?.let { url ->
                TextButton(onClick = { openUrl(context, url) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.history_view_explorer))
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, monospace: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontFamily = if (monospace) FontFamily.Monospace else null)
    }
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
