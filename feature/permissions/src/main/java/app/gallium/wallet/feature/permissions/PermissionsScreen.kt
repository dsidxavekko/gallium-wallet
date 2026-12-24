package app.gallium.wallet.feature.permissions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.TokenAllowance
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ExplainLink
import app.gallium.wallet.core.ui.GroupedTile
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.TransactionPreviewCard
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.tokenAmount
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsScreen(onClose: () -> Unit, viewModel: PermissionsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val appChecks by viewModel.appChecks.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    val back = { if (!viewModel.onBack()) onClose() }
    BackHandler { back() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.permissions_biometrics_title),
        cancelLabel = stringResource(R.string.permissions_biometrics_cancel),
        confirmPayment = true,
    )
    val approve: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { authenticator.authenticate(it, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin) }
        } else {
            approval.startPin()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.permissions_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val pin = approvalState as? SigningApproval.State.Pin
            if (pin != null) {
                PinApproval(
                    title = stringResource(R.string.permissions_pin_title),
                    entered = pin.entered,
                    length = PinRules.LENGTH,
                    wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
                    lockedOut = pin.message is PinCheck.LockedOut,
                    onDigit = approval::onDigit,
                    onBackspace = approval::onBackspace,
                )
                return@Box
            }
            when (val s = state) {
                PermissionsState.Loading -> Busy(stringResource(R.string.permissions_loading))
                PermissionsState.Working -> Busy(stringResource(R.string.permissions_working))
                PermissionsState.Unavailable -> Centered {
                    Text(stringResource(R.string.permissions_unavailable, viewModel.networkName), textAlign = TextAlign.Center)
                }
                PermissionsState.Error -> Centered {
                    Text(stringResource(R.string.permissions_error), textAlign = TextAlign.Center)
                    Button(onClick = viewModel::refresh) { Text(stringResource(R.string.permissions_retry)) }
                }
                is PermissionsState.Loaded -> PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = viewModel::refresh) {
                    PermissionList(
                        s,
                        onRemove = viewModel::onRemove,
                        appChecks = if (viewModel.appCheckAvailable) appChecks else null,
                        onCheckApp = viewModel::onCheckApp,
                    )
                }
                is PermissionsState.Confirm -> ConfirmRemoval(s, viewModel.owner, onConfirm = approve)
            }
        }
    }
}

/**
 * [appChecks] is null when the build has no server: no card offers "Check this app" then. Otherwise it holds the
 * checks asked for so far, by spender.
 */
@Composable
internal fun PermissionList(
    state: PermissionsState.Loaded,
    onRemove: (TokenAllowance) -> Unit,
    appChecks: Map<EvmAddress, AppCheck>? = null,
    onCheckApp: (EvmAddress) -> Unit = {},
) {
    val cascade = rememberCascade()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "intro") {
            Column(Modifier.padding(horizontal = 8.dp)) {
                Text(
                    stringResource(R.string.permissions_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ExplainLink(TermIds.PERMISSION, Modifier.offset(x = (-12).dp))
            }
        }
        if (state.incomplete) {
            item(key = "incomplete") {
                Text(
                    stringResource(R.string.permissions_incomplete),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
        state.notice?.let { notice ->
            item(key = "notice") {
                val (text, error) = when (notice) {
                    Notice.Removed -> stringResource(R.string.permissions_done) to false
                    is Notice.Failed -> stringResource(
                        when (notice.reason) {
                            SendFailure.NotSent -> R.string.permissions_failed_not_sent
                            SendFailure.Reverted -> R.string.permissions_failed_reverted
                            SendFailure.Unknown -> R.string.permissions_failed_unknown
                        },
                    ) to true
                }
                val scheme = MaterialTheme.colorScheme
                Surface(
                    modifier = Modifier.fillMaxWidth().animateItem(),
                    shape = MaterialTheme.shapes.large,
                    color = if (error) scheme.errorContainer else GalliumTheme.colors.successContainer,
                    contentColor = if (error) scheme.onErrorContainer else GalliumTheme.colors.onSuccessContainer,
                ) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(if (error) CoreUiR.drawable.ic_error else CoreUiR.drawable.ic_check_circle), contentDescription = null)
                        Text(text, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        // "You're all set" only when everything was looked at.
        if (state.items.isEmpty() && !state.incomplete) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.permissions_empty),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.animateItem().padding(start = 8.dp, end = 8.dp, top = 24.dp),
                )
            }
        }
        if (state.items.isNotEmpty()) {
            item(key = "list") { ListGroup(Modifier.animateItem()) {
                    state.items.forEachIndexed { index, item ->
                        PermissionCard(
                            item,
                            onRemove,
                            checkOffered = appChecks != null,
                            check = appChecks?.get(item.spender),
                            onCheckApp = onCheckApp,
                            modifier = Modifier.cascade(cascade, index),
                        )
                    }
                } }
        }
    }
}

@Composable
private fun PermissionCard(
    item: TokenAllowance,
    onRemove: (TokenAllowance) -> Unit,
    checkOffered: Boolean,
    check: AppCheck?,
    onCheckApp: (EvmAddress) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The symbol a contract reports is whatever it likes ("USDC"): only Circle's own address names the token.
    val official = item.official
    val symbol = official?.symbol ?: stringResource(CoreUiR.string.preview_unknown_token)
    // A stranger's token can't take the person's dollars or euros: no red alarm for it, just what it is.
    val danger = official != null && item.unlimited
    val scheme = MaterialTheme.colorScheme
    GroupedTile(modifier) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Unlimited permissions are the dangerous ones: they get the error tint; limited ones are amber.
            Surface(
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = when {
                    official == null -> scheme.surfaceVariant
                    danger -> scheme.errorContainer
                    else -> GalliumTheme.colors.warningContainer
                },
                contentColor = when {
                    official == null -> scheme.onSurfaceVariant
                    danger -> scheme.onErrorContainer
                    else -> GalliumTheme.colors.onWarningContainer
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(CoreUiR.drawable.ic_key), contentDescription = null, modifier = Modifier.size(24.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.spenderName ?: stringResource(R.string.permissions_unknown_app), style = MaterialTheme.typography.titleMedium)
                Text(
                    shortAddress(item.spender),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    when {
                        official == null -> stringResource(R.string.permissions_foreign_token)
                        item.unlimited -> stringResource(R.string.permissions_unlimited, symbol)
                        else -> stringResource(R.string.permissions_limited, tokenAmount(item.amount, item.tokenInfo.decimals, symbol))
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = when {
                        official == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        danger -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (danger) FontWeight.SemiBold else null,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.lastApprovedAt?.let { stringResource(R.string.permissions_given, formatDate(it, LocalConfiguration.current.locales[0])) }.orEmpty(),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = { onRemove(item) }) { Text(stringResource(R.string.permissions_revoke)) }
                }
                if (checkOffered) AppCheckSection(check, onCheck = { onCheckApp(item.spender) })
            }
        }
    }
}

/** "Check this app" ([check] is null until asked for): a text button, then a coloured note with the server's opinion of the app. Advice only. */
@Composable
private fun AppCheckSection(check: AppCheck?, onCheck: () -> Unit) {
    when (check) {
        null -> TextButton(onClick = onCheck, modifier = Modifier.offset(x = (-12).dp)) {
            Text(stringResource(R.string.permissions_check_button))
        }
        AppCheck.Checking -> Row(
            Modifier.padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.permissions_check_checking), style = MaterialTheme.typography.bodyMedium)
        }
        AppCheck.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.permissions_check_failed),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onCheck) { Text(stringResource(R.string.permissions_retry)) }
        }
        is AppCheck.Done -> {
            val colors = GalliumTheme.colors
            val scheme = MaterialTheme.colorScheme
            val level = check.risk.level
            val (container, content) = when (level) {
                RiskLevel.Green -> colors.successContainer to colors.onSuccessContainer
                RiskLevel.Yellow -> colors.warningContainer to colors.onWarningContainer
                RiskLevel.Red -> scheme.errorContainer to scheme.onErrorContainer
            }
            val icon = when (level) {
                RiskLevel.Green -> CoreUiR.drawable.ic_verified_user
                RiskLevel.Yellow -> CoreUiR.drawable.ic_warning
                RiskLevel.Red -> CoreUiR.drawable.ic_error
            }
            val title = when (level) {
                RiskLevel.Green -> R.string.permissions_check_green
                RiskLevel.Yellow -> R.string.permissions_check_yellow
                RiskLevel.Red -> R.string.permissions_check_red
            }
            // The server writes English only: its words when it sent fit ones and the app is in English, else ours.
            val fallback = when (level) {
                RiskLevel.Green -> R.string.permissions_check_green_text
                RiskLevel.Yellow -> R.string.permissions_check_yellow_text
                RiskLevel.Red -> R.string.permissions_check_red_text
            }
            Surface(
                color = container,
                contentColor = content,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                        Text(check.risk.summary?.takeIf { LocalConfiguration.current.locales[0].language == "en" } ?: stringResource(fallback), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfirmRemoval(state: PermissionsState.Confirm, owner: EvmAddress, onConfirm: () -> Unit) {
    val ready = state.preview != null && state.problem == null && state.preview.simulation.dryRun !is DryRun.Fails
    StepLayout(bottom = { BigButton(stringResource(R.string.permissions_confirm_button), onClick = onConfirm, enabled = ready) }) {
        Text(stringResource(R.string.permissions_confirm_title), style = MaterialTheme.typography.headlineSmall)
        when {
            state.problem == ConfirmProblem.NotEnoughForFee ->
                Text(stringResource(R.string.permissions_not_enough), color = MaterialTheme.colorScheme.error)
            state.problem == ConfirmProblem.Network ->
                Text(stringResource(R.string.permissions_error), color = MaterialTheme.colorScheme.error)
            state.preview != null -> TransactionPreviewCard(state.preview, owner)
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.permissions_checking))
            }
        }
    }
}

@Composable
private fun Busy(text: String) = Centered {
    CircularProgressIndicator()
    Text(text)
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) { content() }
}

private fun formatDate(unixSeconds: Long, locale: Locale): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(unixSeconds * 1000))
