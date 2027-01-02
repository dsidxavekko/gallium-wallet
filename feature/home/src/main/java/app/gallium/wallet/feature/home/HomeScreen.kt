package app.gallium.wallet.feature.home

import androidx.compose.foundation.layout.offset
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.PublisherMessage
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.AssetIcon
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.LetterBadge
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.NetworkLabel
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.SkeletonBox
import app.gallium.wallet.core.ui.displayName
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.SharedKeys
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.fadesAsContainerGrows
import app.gallium.wallet.core.ui.motion.pressScale
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.motion.rememberSharedContainer
import app.gallium.wallet.core.ui.motion.sharedContainerButton
import app.gallium.wallet.core.ui.motion.valueChange
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Home with live data: refreshes the balance every time the screen comes back into view. */
@Composable
fun HomeRoute(
    onSend: (Asset?) -> Unit,
    onReceive: () -> Unit,
    onSettings: () -> Unit,
    onSwap: () -> Unit = {},
    onTutorial: () -> Unit = {},
    onBackupCheck: () -> Unit = {},
    onNotes: () -> Unit = {},
    onCloudBackup: () -> Unit = {},
    onToken: (EvmAddress, hidden: Boolean) -> Unit = { _, _ -> },
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HomeScreen(
        state = state,
        onRefresh = { viewModel.refresh(manual = true) },
        onSend = {
            viewModel.actionUsed(HomeAction.SEND)
            onSend(null)
        },
        onAsset = onSend,
        onToken = { token -> onToken(token, state.hiddenTokens.any { it.token == token }) },
        onReceive = {
            viewModel.actionUsed(HomeAction.RECEIVE)
            onReceive()
        },
        onSettings = onSettings,
        onSwap = onSwap,
        onTutorial = onTutorial,
        onDismissTutorial = viewModel::dismissTutorial,
        onBackupCheck = onBackupCheck,
        onNotes = onNotes,
        onDismissNotes = viewModel::dismissNotes,
        onCloudBackup = onCloudBackup,
        onSnoozeBackupCheck = viewModel::snoozeBackupCheck,
        onLock = viewModel::lockNow,
        onDismissHint = viewModel::dismissHint,
        // No browser on the phone: nothing to open, the card stays.
        onDownloadUpdate = { runCatching { uriHandler.openUri(WEBSITE) } },
        onDismissUpdate = viewModel::dismissUpdate,
        onDismissMessage = viewModel::dismissMessage,
    )
}

/** Where new releases are published. */
private const val WEBSITE = "https://dsidxavekko.github.io/gallium-wallet/"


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
    onSwap: () -> Unit = {},
    onAsset: (Asset) -> Unit = {},
    onToken: (EvmAddress) -> Unit = {},
    onTutorial: () -> Unit = {},
    onDismissTutorial: () -> Unit = {},
    onBackupCheck: () -> Unit = {},
    onCloudBackup: () -> Unit = {},
    onSnoozeBackupCheck: () -> Unit = {},
    onNotes: () -> Unit = {},
    onDismissNotes: () -> Unit = {},
    onLock: () -> Unit = {},
    onDismissHint: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onDismissUpdate: () -> Unit = {},
    onDismissMessage: () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                // A label, not a button: the network can't be changed here.
                title = { NetworkLabel(state.networkName) },
                actions = {
                    // Emergency lock: the lock screen shows at once, no need to wait for the background timeout.
                    IconButton(onClick = onLock) {
                        Icon(
                            painter = painterResource(CoreUiR.drawable.ic_lock),
                            contentDescription = stringResource(R.string.home_lock),
                        )
                    }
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
                BalanceCard(state)
                ActionButtons(state.swapAvailable, onSend, onReceive, onSwap)
                AnimatedVisibility(state.message != null, enter = sectionEnter, exit = sectionExit) {
                    val message = rememberLast(state.message)
                    Column {
                        Spacer(Modifier.height(8.dp))
                        if (message != null) MessageCard(message, onDismissMessage)
                    }
                }
                AnimatedVisibility(state.newVersion != null, enter = sectionEnter, exit = sectionExit) {
                    val version = rememberLast(state.newVersion)
                    Column {
                        Spacer(Modifier.height(8.dp))
                        if (version != null) UpdateCard(version, onDownloadUpdate, onDismissUpdate)
                    }
                }
                AnimatedVisibility(state.hint != null, enter = sectionEnter, exit = sectionExit) {
                    // Keeps the last hint while the card fades out.
                    val hint = rememberLast(state.hint)
                    if (hint != null) HintCard(hint, onDismissHint)
                }
                AnimatedVisibility(state.showBackupCheck, enter = sectionEnter, exit = sectionExit) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        BackupCard(state.offerCloudBackup, onBackupCheck, onCloudBackup, onSnoozeBackupCheck)
                    }
                }
                AnimatedVisibility(state.offerNotes, enter = sectionEnter, exit = sectionExit) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        NotesCard(onNotes, onDismissNotes)
                    }
                }
                AnimatedVisibility(state.showTutorial, enter = sectionEnter, exit = sectionExit) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        TutorialCard(onTutorial, onDismissTutorial)
                    }
                }
                // Sections fade and grow in once their data arrives, instead of popping into place.
                AnimatedVisibility(state.assets.isNotEmpty(), enter = sectionEnter, exit = sectionExit) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(stringResource(R.string.home_assets))
                        AssetList(state.assets, state.leftOut, onAsset)
                        if (state.otherTokens.isNotEmpty()) OtherTokenList(state.otherTokens, dimmed = false, onToken)
                        if (state.hiddenTokens.isNotEmpty()) HiddenTokens(state.hiddenTokens, onToken)
                    }
                }
            }
        }
    }
}

/** The total balance on a tinted card: the heart of the app. */
@Composable
private fun BalanceCard(state: HomeUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(Motion.snappy())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                // "Dollars" / "Euros" only while a needed euro rate isn't known yet.
                text = stringResource(
                    when (state.balanceLabel) {
                        BalanceLabel.TOTAL -> R.string.home_total_balance
                        BalanceLabel.DOLLARS -> R.string.home_dollars
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            // A new balance slides up into place; the same balance on a quiet refresh doesn't move.
            AnimatedContent(
                targetState = state.balanceText,
                transitionSpec = { valueChange() },
                label = "balance",
            ) { text ->
                when {
                    text != null -> BalanceText(text)
                    // First load: a placeholder where the number will be. After a failure, a plain "…".
                    !state.error -> BalanceSkeleton()
                    else -> BalanceText(stringResource(R.string.home_balance_loading))
                }
            }
            // The same total in the chosen national currency, smaller, under the dollars.
            state.secondaryText?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            // Just the label and the number; a problem shows up here only while there is one.
            AnimatedVisibility(state.error) {
                Text(
                    text = stringResource(R.string.home_balance_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * Send, Receive and (when the network has a pool) Swap under the balance card, not on it: the card alone can
 * later be swiped to switch wallets (like cards in Google Pay) while the buttons stay put. Square buttons
 * sharing one row, icon over label.
 */
@Composable
private fun ActionButtons(swapAvailable: Boolean, onSend: () -> Unit, onReceive: () -> Unit, onSwap: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val send = remember { MutableInteractionSource() }
        val receive = remember { MutableInteractionSource() }
        val swap = remember { MutableInteractionSource() }
        // Send and Receive grow into the screen they open (see GalliumNavHost).
        val sendContainer = rememberSharedContainer(SharedKeys.SEND)
        val receiveContainer = rememberSharedContainer(SharedKeys.RECEIVE)
        Button(
            onClick = onSend,
            modifier = Modifier.weight(1f).aspectRatio(1f).sharedContainerButton(sendContainer).pressScale(send, pressedScale = 0.96f),
            shape = MaterialTheme.shapes.extraLarge,
            contentPadding = ActionPadding,
            interactionSource = send,
        ) {
            ActionLabel(CoreUiR.drawable.ic_send, stringResource(R.string.home_send), Modifier.fadesAsContainerGrows(sendContainer))
        }
        FilledTonalButton(
            onClick = onReceive,
            modifier = Modifier.weight(1f).aspectRatio(1f).sharedContainerButton(receiveContainer).pressScale(receive, pressedScale = 0.96f),
            shape = MaterialTheme.shapes.extraLarge,
            contentPadding = ActionPadding,
            interactionSource = receive,
        ) {
            ActionLabel(CoreUiR.drawable.ic_receive, stringResource(R.string.home_receive), Modifier.fadesAsContainerGrows(receiveContainer))
        }
        if (swapAvailable) {
            val swapName = stringResource(R.string.home_swap)
            FilledTonalButton(
                onClick = onSwap,
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .pressScale(swap, pressedScale = 0.96f)
                    // The label is short to fit; spoken, it says what the swap is.
                    .semantics { contentDescription = swapName },
                shape = MaterialTheme.shapes.extraLarge,
                contentPadding = ActionPadding,
                interactionSource = swap,
            ) {
                ActionLabel(CoreUiR.drawable.ic_currency_exchange, stringResource(R.string.home_swap_short))
            }
        }
    }
}

/** Simple mode: one sentence about the action to try next, gone once it was tried or dismissed. */
@Composable
private fun HintCard(action: HomeAction, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(CoreUiR.drawable.ic_lightbulb), contentDescription = null)
                Text(
                    stringResource(if (action == HomeAction.RECEIVE) R.string.home_hint_receive else R.string.home_hint_send),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            ) { Text(stringResource(R.string.home_hint_dismiss)) }
        }
    }
}

/** The publisher's message for everyone: amber when it is a [PublisherMessage.warning], calm otherwise. */
@Composable
private fun MessageCard(message: PublisherMessage, onClose: () -> Unit) {
    val container = if (message.warning) GalliumTheme.colors.warningContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (message.warning) GalliumTheme.colors.onWarningContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            Modifier.padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(if (message.warning) CoreUiR.drawable.ic_warning else CoreUiR.drawable.ic_info), contentDescription = null)
            Text(
                message.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.home_message_close))
            }
        }
    }
}

/** A newer release is out: where to get it. */
@Composable
private fun UpdateCard(version: String, onDownload: () -> Unit, onLater: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(CoreUiR.drawable.ic_arrow_downward), contentDescription = null)
                Text(stringResource(R.string.home_update_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.home_update_body, version),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onLater) { Text(stringResource(R.string.home_update_later)) }
                Button(onClick = onDownload) { Text(stringResource(R.string.home_update_download)) }
            }
        }
    }
}

/** Now and then: "do you still have your recovery phrase?". Cautionary amber, not an alarm. */
@Composable
private fun BackupCard(offerCloud: Boolean, onCheck: () -> Unit, onCloud: () -> Unit, onLater: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = GalliumTheme.colors.warningContainer,
            contentColor = GalliumTheme.colors.onWarningContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(CoreUiR.drawable.ic_key), contentDescription = null)
                Text(stringResource(R.string.home_backup_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.home_backup_body),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (offerCloud) {
                TextButton(
                    onClick = onCloud,
                    // Its text starts where the text above does.
                    modifier = Modifier.offset(x = (-12).dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = GalliumTheme.colors.onWarningContainer),
                ) { Text(stringResource(R.string.home_backup_cloud)) }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(
                    onClick = onLater,
                    colors = ButtonDefaults.textButtonColors(contentColor = GalliumTheme.colors.onWarningContainer),
                ) { Text(stringResource(R.string.home_backup_later)) }
                Button(
                    onClick = onCheck,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GalliumTheme.colors.warning,
                        contentColor = GalliumTheme.colors.onWarning,
                    ),
                ) { Text(stringResource(R.string.home_backup_check)) }
            }
        }
    }
}

/** Offers payment notes to a wallet nobody can write a note to yet. A friendly invitation, not a warning. */
@Composable
private fun NotesCard(onTurnOn: () -> Unit, onLater: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null)
                Text(stringResource(R.string.home_notes_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.home_notes_body),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onLater) { Text(stringResource(R.string.home_notes_later)) }
                Button(onClick = onTurnOn) { Text(stringResource(R.string.home_notes_turn_on)) }
            }
        }
    }
}

/** An invitation to the first-transfer tutorial, for newcomers on testnet. */
@Composable
private fun TutorialCard(onStart: () -> Unit, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(CoreUiR.drawable.ic_lightbulb), contentDescription = null)
                Text(stringResource(R.string.home_tutorial_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.home_tutorial_body),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                // Buttons in the card's own tertiary tones, not the app's primary blue.
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
                ) { Text(stringResource(R.string.home_tutorial_dismiss)) }
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                ) { Text(stringResource(R.string.home_tutorial_start)) }
            }
        }
    }
}

/** Where the balance will be, while it loads: a bar about the size of "$1,234.56", tinted for the card. */
@Composable
private fun BalanceSkeleton() {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    val loading = stringResource(CoreUiR.string.loading)
    SkeletonBox(
        width = 220.dp,
        height = 48.dp,
        modifier = Modifier.padding(vertical = 8.dp).semantics { contentDescription = loading },
        shape = MaterialTheme.shapes.medium,
        base = ink.copy(alpha = 0.10f),
        highlight = ink.copy(alpha = 0.22f),
    )
}

/** The big number on one line: a long balance shrinks instead of wrapping. */
@Composable
private fun BalanceText(text: String) {
    val style = MaterialTheme.typography.displayLarge
    Text(
        text = text,
        style = style,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = style.fontSize),
    )
}

/** Icon over a one-line label, centered in a square button; a long translation shrinks instead of wrapping. */
@Composable
private fun ActionLabel(@DrawableRes icon: Int, text: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp))
        val style = MaterialTheme.typography.titleMedium
        Text(
            text = text,
            style = style,
            maxLines = 1,
            // Smaller still at a large font size with a long translation, and an ellipsis rather than a cut-off word.
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
        )
    }
}

private val ActionPadding = PaddingValues(8.dp)

private val sectionEnter = fadeIn(tween(Motion.MEDIUM, delayMillis = 60)) + expandVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate))
private val sectionExit = fadeOut(tween(Motion.SHORT)) + shrinkVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate))

/** [value], or the last non-null one: content that is animating out keeps showing what it had. */
@Composable
private fun <T : Any> rememberLast(value: T?): T? {
    val last = remember { mutableStateOf(value) }
    if (value != null) last.value = value
    return last.value
}

/** Every asset the wallet holds; tapping one starts sending it. */
@Composable
private fun AssetList(assets: List<AssetLine>, leftOut: Set<Asset>, onAsset: (Asset) -> Unit) {
    val cascade = rememberCascade()
    ListGroup {
        assets.forEachIndexed { index, line ->
            GroupedItem(
                modifier = Modifier.cascade(cascade, index),
                leading = { AssetIcon(line.asset) },
                headline = { Text(line.asset.displayName(), style = MaterialTheme.typography.titleMedium) },
                supporting = { Text(line.asset.symbol) },
                trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(line.text, style = MaterialTheme.typography.titleMedium)
                        // USYC has no price on Arc: say so where it's listed, not on the balance card.
                        val note = line.usdText?.let { "\u200E$it" } ?: if (line.asset in leftOut) stringResource(R.string.home_not_in_total) else null
                        note?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                onClick = { onAsset(line.asset) },
            )
        }
    }
}

/** Tokens that aren't Circle's: their own symbol, no dollar value (Arc has no prices for them). Tapping one checks it. */
@Composable
private fun OtherTokenList(tokens: List<OtherTokenLine>, dimmed: Boolean, onToken: (EvmAddress) -> Unit) {
    ListGroup(Modifier.alpha(if (dimmed) DIMMED else 1f)) {
        tokens.forEach { line ->
            GroupedItem(
                leading = {
                    LetterBadge(
                        text = line.symbol?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                        container = MaterialTheme.colorScheme.surfaceContainerHighest,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                headline = { Text(line.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supporting = line.symbol?.let { { Text(it, maxLines = 1) } },
                trailing = line.balance?.let { { Text(it, style = MaterialTheme.typography.titleMedium) } },
                onClick = { onToken(line.token) },
            )
        }
    }
}

/** Junk is tucked away, not deleted: one row that opens the list. */
@Composable
private fun HiddenTokens(tokens: List<OtherTokenLine>, onToken: (EvmAddress) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val turn by animateFloatAsState(if (open) (if (rtl) -90f else 90f) else 0f, label = "chevron")
    ListGroup {
        GroupedItem(
            leading = { Icon(painterResource(CoreUiR.drawable.ic_visibility_off), contentDescription = null) },
            headline = { Text(pluralStringResource(R.plurals.home_hidden_tokens, tokens.size, tokens.size)) },
            supporting = { Text(stringResource(R.string.home_hidden_tokens_hint)) },
            trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.rotate(turn)) },
            onClick = { open = !open },
        )
    }
    AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        OtherTokenList(tokens, dimmed = true, onToken)
    }
}

private const val DIMMED = 0.6f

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
