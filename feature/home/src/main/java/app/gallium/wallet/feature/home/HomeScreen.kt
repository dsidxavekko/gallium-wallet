package app.gallium.wallet.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.ActivityRow
import app.gallium.wallet.core.ui.AssetIcon
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.GroupedTile
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.NetworkLabel
import app.gallium.wallet.core.ui.displayName
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

/** Home with live data: refreshes the balance every time the screen comes back into view. */
@Composable
fun HomeRoute(
    onSend: (Asset?) -> Unit,
    onReceive: () -> Unit,
    onSettings: () -> Unit,
    onHistory: () -> Unit = {},
    onActivity: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HomeScreen(
        state = state,
        onRefresh = { viewModel.refresh(manual = true) },
        onSend = { onSend(null) },
        onAsset = onSend,
        onReceive = onReceive,
        onSettings = onSettings,
        onHistory = onHistory,
        onActivity = onActivity,
    )
}

/**
 * Single main screen: total balance in dollars and large Send / Receive buttons.
 * Everything else opens as a nested screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onAsset: (Asset) -> Unit = {},
    onHistory: () -> Unit = {},
    onActivity: (String) -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                // A label, not a button: the network can't be changed here.
                title = { NetworkLabel(state.networkName) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(
                            painter = painterResource(CoreUiR.drawable.ic_settings),
                            contentDescription = stringResource(R.string.home_settings),
                        )
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BalanceCard(state, onSend, onReceive)
                if (state.assets.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    SectionHeader(stringResource(R.string.home_assets))
                    AssetList(state.assets, onAsset)
                }
                state.recent?.let { recent ->
                    Spacer(Modifier.height(8.dp))
                    Recent(recent, state.names, onHistory, onActivity)
                }
            }
        }
    }
}

/** The dollar balance on a tinted card, with Send and Receive right under it: the heart of the app. */
@Composable
private fun BalanceCard(state: HomeUiState, onSend: () -> Unit, onReceive: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                // "Dollars" / "Euros" only while a needed euro rate isn't known yet.
                text = stringResource(
                    when (state.balanceLabel) {
                        BalanceLabel.TOTAL -> R.string.home_total_balance
                        BalanceLabel.DOLLARS -> R.string.home_dollars
                        BalanceLabel.EUROS -> R.string.home_euros
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            BalanceText(state.balanceText ?: stringResource(R.string.home_balance_loading))
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(if (state.error) R.string.home_balance_error else R.string.home_fees_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.error) MaterialTheme.colorScheme.error else LocalContentColor.current.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
            )
            if (Asset.USYC in state.leftOut) {
                Text(
                    text = stringResource(R.string.home_usyc_not_counted),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = onSend, modifier = Modifier.weight(1f).height(56.dp)) {
                    ButtonLabel(CoreUiR.drawable.ic_send, stringResource(R.string.home_send))
                }
                // A surface-coloured button reads clearly on the tinted card in every wallpaper palette.
                Button(
                    onClick = onReceive,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    ButtonLabel(CoreUiR.drawable.ic_receive, stringResource(R.string.home_receive))
                }
            }
        }
    }
}

/**
 * The big number on one line: a long balance shrinks instead of wrapping, and the "≈" of a converted total
 * is drawn smaller so the digits stay the focus.
 */
@Composable
private fun BalanceText(text: String) {
    val style = MaterialTheme.typography.displayLarge
    val approx = text.startsWith(APPROX)
    val shown = buildAnnotatedString {
        if (approx) {
            withStyle(SpanStyle(fontSize = style.fontSize * 0.6f)) { append(APPROX) }
            append(text.removePrefix(APPROX))
        } else {
            append(text)
        }
    }
    Text(
        text = shown,
        style = style,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = style.fontSize),
    )
}

private const val APPROX = "≈ "

@Composable
private fun ButtonLabel(@DrawableRes icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** The latest few activities and "See all". */
@Composable
private fun Recent(recent: List<Activity>, names: Map<EvmAddress, String>, onHistory: () -> Unit, onActivity: (String) -> Unit) {
    SectionHeader(
        stringResource(R.string.home_recent),
        action = if (recent.isNotEmpty()) stringResource(R.string.home_see_all) else null,
        onAction = onHistory,
    )
    if (recent.isEmpty()) {
        ListGroup {
            GroupedTile {
                Text(
                    stringResource(R.string.home_no_activity),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        ListGroup {
            recent.forEach { activity -> ActivityRow(activity, names, onClick = { onActivity(activity.hash) }) }
        }
    }
}

/** Every asset the wallet holds; tapping one starts sending it. */
@Composable
private fun AssetList(assets: List<AssetLine>, onAsset: (Asset) -> Unit) {
    ListGroup {
        assets.forEach { line ->
            GroupedItem(
                leading = { AssetIcon(line.asset) },
                headline = { Text(line.asset.displayName(), style = MaterialTheme.typography.titleMedium) },
                supporting = { Text(line.asset.symbol) },
                trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(line.text, style = MaterialTheme.typography.titleMedium)
                        line.usdText?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                onClick = { onAsset(line.asset) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    GalliumTheme {
        HomeScreen(
            state = HomeUiState(networkName = "Arc Testnet", balanceText = "$31.02"),
            onRefresh = {},
            onSend = {},
            onReceive = {},
            onSettings = {},
        )
    }
}
