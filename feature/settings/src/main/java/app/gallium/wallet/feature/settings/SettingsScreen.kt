package app.gallium.wallet.feature.settings

import androidx.compose.ui.semantics.role
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.FlowRow
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.ui.ExplainLink
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.GroupedTile
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.theme.seededColorScheme
import java.util.Currency

/**
 * What a notification switch does when flipped: turning one on asks for the permission first, unless it is granted.
 */
@Composable
internal fun rememberAlertSwitches(
    setAlert: (AlertSwitch, Boolean) -> Unit,
    onBlocked: () -> Unit,
): (AlertSwitch) -> (Boolean) -> Unit {
    val context = LocalContext.current
    // Which switch asked for the permission, so the answer turns on the right one. Saved: the screen can be
    // recreated (a rotation) while the system's dialog is up.
    var asking by rememberSaveable { mutableStateOf(AlertSwitch.Incoming) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) setAlert(asking, true) else onBlocked()
    }
    return { which ->
        { enabled ->
            val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            when {
                !enabled -> setAlert(which, false)
                allowed -> setAlert(which, true)
                else -> {
                    asking = which
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}

@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onPermissions: () -> Unit,
    onContacts: () -> Unit,
    onBackupCheck: () -> Unit = {},
    onShowPhrase: () -> Unit = {},
    onCloudBackup: (() -> Unit)? = null,
    onSecurity: () -> Unit = {},
    onAccess: () -> Unit = {},
    onNotes: () -> Unit = {},
    onFeedback: () -> Unit = {},
    onSafety: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val accentColor by viewModel.accentColor.collectAsStateWithLifecycle()
    val totalCurrency by viewModel.totalCurrency.collectAsStateWithLifecycle()
    val incomingAlerts by viewModel.incomingAlerts.collectAsStateWithLifecycle()
    val suspiciousAlerts by viewModel.suspiciousAlerts.collectAsStateWithLifecycle()
    val simpleMode by viewModel.simpleMode.collectAsStateWithLifecycle()
    val unsavedChanges by viewModel.unsavedChanges.collectAsStateWithLifecycle()
    val bigPayment by viewModel.bigPayment.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Android 13+ asks before an app may notify. Turning the switch on without it would do nothing.
    var notificationsBlocked by remember { mutableStateOf(false) }
    val setAlert: (AlertSwitch, Boolean) -> Unit = { which, enabled ->
        when (which) {
            AlertSwitch.Incoming -> viewModel.setIncomingAlerts(enabled)
            AlertSwitch.Suspicious -> viewModel.setSuspiciousAlerts(enabled)
        }
    }
    val alertSwitch = rememberAlertSwitches(setAlert, onBlocked = { notificationsBlocked = true })
    if (notificationsBlocked) {
        NotificationsBlockedDialog(
            onOpenSettings = {
                notificationsBlocked = false
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
            onDismiss = { notificationsBlocked = false },
        )
    }
    SettingsScreen(
        unsavedChanges = unsavedChanges,
        incomingAlerts = incomingAlerts,
        onIncomingAlerts = alertSwitch(AlertSwitch.Incoming),
        suspiciousAlerts = suspiciousAlerts,
        onSuspiciousAlerts = alertSwitch(AlertSwitch.Suspicious),
        simpleMode = simpleMode,
        onSimpleMode = viewModel::setSimpleMode,
        themeMode = themeMode,
        onThemeMode = viewModel::setThemeMode,
        accentColor = accentColor,
        onAccentColor = viewModel::setAccentColor,
        totalCurrency = totalCurrency,
        onTotalCurrency = viewModel::setTotalCurrency,
        onBack = onBack,
        onPermissions = onPermissions,
        onContacts = onContacts,
        onBackupCheck = onBackupCheck.takeUnless { viewModel.isDecoy },
        onShowPhrase = onShowPhrase.takeUnless { viewModel.isDecoy },
        onCloudBackup = onCloudBackup.takeUnless { viewModel.isDecoy },
        onSecurity = onSecurity,
        onAccess = onAccess,
        onNotes = onNotes.takeUnless { viewModel.isDecoy },
        onFeedback = onFeedback.takeIf { viewModel.feedbackAvailable },
        onSafety = onSafety,
        bigPayment = bigPayment,
        onBigPayment = viewModel::setBigPayment,
        network = viewModel.network,
        onNetwork = { chosen ->
            viewModel.saveNetwork(chosen)
            restartApp(context)
        },
    )
}

/** Settings list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    themeMode: ThemeMode?,
    onThemeMode: (ThemeMode) -> Unit,
    onBack: () -> Unit,
    onPermissions: () -> Unit,
    onContacts: () -> Unit = {},
    totalCurrency: Fiat? = Fiat.USD,
    onTotalCurrency: (Fiat) -> Unit = {},
    onBackupCheck: (() -> Unit)? = {},
    onCloudBackup: (() -> Unit)? = null,
    /** The "Show recovery phrase" link; null hides it (previews, screenshots, the decoy wallet). */
    onShowPhrase: (() -> Unit)? = null,
    accentColor: AccentColor? = AccentColor.WALLPAPER,
    onAccentColor: (AccentColor) -> Unit = {},
    network: ArcNetwork = ArcNetwork.TESTNET,
    onNetwork: (ArcNetwork) -> Unit = {},
    incomingAlerts: Boolean? = false,
    onIncomingAlerts: (Boolean) -> Unit = {},
    suspiciousAlerts: Boolean? = false,
    onSuspiciousAlerts: (Boolean) -> Unit = {},
    /** Simple mode hides the advanced rows (permissions). Null until read. */
    simpleMode: Boolean? = false,
    onSimpleMode: (Boolean) -> Unit = {},
    /** The "PIN and fingerprint" link; null hides it (previews, screenshots). */
    onSecurity: (() -> Unit)? = null,
    onAccess: (() -> Unit)? = null,
    /** The "Receive notes" link; null hides it (previews, screenshots, the decoy wallet). */
    onNotes: (() -> Unit)? = null,
    /** The "Send feedback" link; null hides it (no server, previews, screenshots, the decoy wallet). */
    onFeedback: (() -> Unit)? = null,
    /** A change couldn't be stored: a note at the top says it won't last. */
    unsavedChanges: Boolean = false,
    /** The "Safety check" link; null hides it (previews, screenshots). */
    onSafety: (() -> Unit)? = null,
    /** The sum from which Send asks once more; [onBigPayment] null hides the row (previews, screenshots). */
    bigPayment: Int? = null,
    onBigPayment: ((Int?) -> Unit)? = null,
) {
    // The network is only changed after a confirmation: mainnet is real money, and the app restarts.
    var switchingTo by remember { mutableStateOf<ArcNetwork?>(null) }
    switchingTo?.let { target ->
        SwitchNetworkDialog(
            target = target,
            onConfirm = {
                switchingTo = null
                onNetwork(target)
            },
            onDismiss = { switchingTo = null },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Every tile cascades in once, top to bottom across both groups.
            val cascade = rememberCascade()
            if (unsavedChanges) {
                Text(
                    stringResource(R.string.settings_unsaved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            ListGroup {
                GroupedItem(
                    modifier = Modifier.cascade(cascade, 0),
                    leading = { SettingsIcon(CoreUiR.drawable.ic_lightbulb) },
                    headline = { Text(stringResource(R.string.settings_simple_mode)) },
                    supporting = { Text(stringResource(R.string.settings_simple_mode_hint)) },
                    trailing = { Switch(checked = simpleMode == true, onCheckedChange = null, enabled = simpleMode != null) },
                    onClick = { simpleMode?.let { onSimpleMode(!it) } },
                )
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader(stringResource(R.string.settings_section_wallet))
            ListGroup {
                onSafety?.let { SettingsLink(CoreUiR.drawable.ic_verified_user, R.string.safety_title, R.string.settings_safety_hint, it, Modifier.cascade(cascade, 0)) }
                SettingsLink(CoreUiR.drawable.ic_contacts, R.string.settings_contacts, R.string.settings_contacts_hint, onContacts, Modifier.cascade(cascade, 0))
                SettingsLink(CoreUiR.drawable.ic_shield, R.string.settings_permissions, R.string.settings_permissions_hint, onPermissions, Modifier.cascade(cascade, 1))
                onBackupCheck?.let { SettingsLink(CoreUiR.drawable.ic_key, R.string.settings_backup, R.string.settings_backup_hint, it, Modifier.cascade(cascade, 3)) }
                onShowPhrase?.let { SettingsLink(CoreUiR.drawable.ic_key, R.string.settings_phrase, R.string.settings_phrase_hint, it, Modifier.cascade(cascade, 3)) }
                onCloudBackup?.let { SettingsLink(CoreUiR.drawable.ic_key, R.string.settings_cloud_backup, R.string.settings_cloud_backup_hint, it, Modifier.cascade(cascade, 3)) }
                onSecurity?.let { SettingsLink(CoreUiR.drawable.ic_lock, R.string.settings_security, R.string.settings_security_hint, it, Modifier.cascade(cascade, 3)) }
                onBigPayment?.let { BigPaymentRow(bigPayment, it, Modifier.cascade(cascade, 3)) }
                onNotes?.let { SettingsLink(CoreUiR.drawable.ic_note, R.string.settings_notes, R.string.settings_notes_hint, it, Modifier.cascade(cascade, 3)) }
                onAccess?.let { SettingsLink(CoreUiR.drawable.ic_visibility, R.string.settings_access, R.string.settings_access_hint, it, Modifier.cascade(cascade, 4)) }
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader(stringResource(R.string.settings_section_alerts))
            ListGroup {
                GroupedItem(
                    modifier = Modifier.cascade(cascade, 5),
                    leading = { SettingsIcon(CoreUiR.drawable.ic_receive) },
                    headline = { Text(stringResource(R.string.settings_incoming_alerts)) },
                    supporting = { Text(stringResource(R.string.settings_incoming_alerts_hint)) },
                    trailing = {
                        // Stays off until the saved choice is read, so it never flashes the wrong way.
                        Switch(checked = incomingAlerts == true, onCheckedChange = null, enabled = incomingAlerts != null)
                    },
                    onClick = { incomingAlerts?.let { onIncomingAlerts(!it) } },
                )
                GroupedItem(
                    modifier = Modifier.cascade(cascade, 6),
                    leading = { SettingsIcon(CoreUiR.drawable.ic_warning) },
                    headline = { Text(stringResource(R.string.settings_suspicious_alerts)) },
                    supporting = { Text(stringResource(R.string.settings_suspicious_alerts_hint)) },
                    trailing = {
                        Switch(checked = suspiciousAlerts == true, onCheckedChange = null, enabled = suspiciousAlerts != null)
                    },
                    onClick = { suspiciousAlerts?.let { onSuspiciousAlerts(!it) } },
                )
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader(stringResource(R.string.settings_section_network))
            ListGroup {
                GroupedTile(Modifier.cascade(cascade, 6)) {
                    NetworkChoice(network) { chosen -> if (chosen != network) switchingTo = chosen }
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader(stringResource(R.string.settings_section_appearance))
            ListGroup {
                GroupedTile(Modifier.cascade(cascade, 7)) { ThemeChoice(themeMode, onThemeMode) }
                GroupedTile(Modifier.cascade(cascade, 8)) { AccentChoice(accentColor, onAccentColor) }
                GroupedTile(Modifier.cascade(cascade, 9)) { CurrencyChoice(totalCurrency, onTotalCurrency) }
            }
            onFeedback?.let {
                Spacer(Modifier.height(8.dp))
                ListGroup {
                    SettingsLink(R.drawable.ic_feedback, R.string.settings_feedback, R.string.settings_feedback_hint, it, Modifier.cascade(cascade, 10))
                }
            }
            AppVersion()
        }
    }
}

/** A row that opens another screen: icon, title, one-line hint, chevron. */
/** "Version 0.3.0 (build 3)" at the bottom, so it is always clear which build is on the phone. Nothing if unknown. */
@Composable
private fun AppVersion() {
    val context = LocalContext.current
    val info = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }
    val name = info?.versionName ?: return
    Text(
        stringResource(R.string.settings_version, name, info.longVersionCode.toInt()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun SettingsLink(@DrawableRes icon: Int, title: Int, hint: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    GroupedItem(
        modifier = modifier,
        leading = { SettingsIcon(icon) },
        headline = { Text(stringResource(title)) },
        supporting = { Text(stringResource(hint)) },
        trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
        onClick = onClick,
    )
}

@Composable
private fun SettingsIcon(@DrawableRes icon: Int) {
    Surface(
        modifier = Modifier.size(40.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

/** "Ask twice before big payments": off, or from which sum. The number counts for dollars and euros alike. */
@Composable
private fun BigPaymentRow(amount: Int?, onChange: (Int?) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.settings_big_payment)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    BIG_PAYMENTS.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = choice == amount, onClick = { open = false; onChange(choice) }, role = Role.RadioButton)
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == amount, onClick = null)
                            Text(bigPaymentText(choice), Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Text(
                        stringResource(R.string.settings_big_payment_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.settings_network_cancel)) } },
        )
    }
    GroupedItem(
        modifier = modifier,
        leading = { SettingsIcon(CoreUiR.drawable.ic_attach_money) },
        headline = { Text(stringResource(R.string.settings_big_payment)) },
        supporting = { Text(bigPaymentText(amount)) },
        trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
        onClick = { open = true },
    )
}

private val BIG_PAYMENTS = listOf(null, 50, 100, 500, 1_000, 5_000)

@Composable
private fun bigPaymentText(amount: Int?): String =
    if (amount == null) stringResource(R.string.settings_big_payment_off) else stringResource(R.string.settings_big_payment_from, "%,d".format(java.util.Locale.US, amount))

/** The two alert switches in Settings → Notifications. */
internal enum class AlertSwitch { Incoming, Suspicious }

@Composable
private fun NotificationsBlockedDialog(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_alerts_blocked_title)) },
        text = { Text(stringResource(R.string.settings_alerts_blocked_text)) },
        confirmButton = { TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings_alerts_blocked_open)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_network_cancel)) } },
    )
}

/** Test money or real money. The hint under the buttons says which one is active. */
@Composable
private fun NetworkChoice(selected: ArcNetwork, onSelect: (ArcNetwork) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_public)
            Text(stringResource(R.string.settings_network), style = MaterialTheme.typography.bodyLarge)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            ArcNetwork.ALL.forEachIndexed { index, network ->
                SegmentedButton(
                    selected = network == selected,
                    onClick = { onSelect(network) },
                    shape = SegmentedButtonDefaults.itemShape(index, ArcNetwork.ALL.size),
                    icon = {},
                ) {
                    Text(stringResource(network.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val real = !selected.isTestnet
        Text(
            stringResource(if (real) R.string.settings_network_hint_mainnet else R.string.settings_network_hint_testnet),
            style = MaterialTheme.typography.bodyMedium,
            color = if (real) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        ExplainLink(if (real) TermIds.MAINNET else TermIds.TESTNET, Modifier.offset(x = (-12).dp))
    }
}

@Composable
private fun SwitchNetworkDialog(target: ArcNetwork, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_network_switch_title, target.name)) },
        text = {
            Text(
                stringResource(
                    when {
                        target.isTestnet -> R.string.settings_network_switch_testnet
                        target.explorerApiAvailable -> R.string.settings_network_switch_mainnet_full
                        else -> R.string.settings_network_switch_mainnet
                    },
                ),
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.settings_network_switch_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_network_cancel)) } },
    )
}

private val ArcNetwork.label: Int
    get() = if (isTestnet) R.string.settings_network_testnet else R.string.settings_network_mainnet

/**
 * Which national currency the total on Home is also shown in, smaller below the dollars ("Only dollars" = none).
 * Only the display changes: balances and payments stay as they are. The row opens a list: there are too many
 * currencies for a row of buttons.
 */
@Composable
private fun CurrencyChoice(selected: Fiat?, onSelect: (Fiat) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (open) {
        CurrencyDialog(selected, onSelect = { open = false; onSelect(it) }, onDismiss = { open = false })
    }
    Column(Modifier.clickable { open = true }.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_currency_exchange)
            Text(stringResource(R.string.settings_currency), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                (selected ?: Fiat.USD).short(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            stringResource(R.string.settings_currency_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun CurrencyDialog(selected: Fiat?, onSelect: (Fiat) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_currency)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Fiat.entries.forEach { currency ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = currency == selected, onClick = { onSelect(currency) }, role = Role.RadioButton)
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = currency == selected, onClick = null)
                        Text(currency.title(), Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_network_cancel)) } },
    )
}

/** What the row shows on the right: the currency symbol, or "Only dollars" when none is chosen. */
@Composable
private fun Fiat.short(): String = if (this == Fiat.USD) stringResource(R.string.settings_currency_none) else symbol

/** "Only dollars" (nothing extra), "€ Euros", and for the other currencies "CZK · Czech koruna" in the app's language. */
@Composable
private fun Fiat.title(): String = when (this) {
    Fiat.USD -> stringResource(R.string.settings_currency_none)
    Fiat.EUR -> stringResource(R.string.settings_currency_eur)
    else -> symbol + " · " + Currency.getInstance(code).getDisplayName(LocalLocale.current.platformLocale)
}

/** The ISO 4217 code: "USD", "CZK". */
private val Fiat.code: String get() = name

@Composable
private fun ThemeChoice(selected: ThemeMode?, onSelect: (ThemeMode) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_contrast)
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyLarge)
        }
        // Chips move to a second line when they don't fit; joined segments would cut "System" short in many languages.
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                    label = { Text(stringResource(mode.label)) },
                    modifier = Modifier.semantics { role = Role.RadioButton },
                )
            }
        }
        Text(
            stringResource(R.string.settings_theme_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * Where the colors come from: the wallpaper, or one of a few fixed accents. Each swatch shows the accent's
 * own primary color for the current light / dark theme; the wallpaper swatch shows the wallpaper's.
 */
@Composable
private fun AccentChoice(selected: AccentColor?, onSelect: (AccentColor) -> Unit) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val swatches = remember(context, dark) {
        AccentColor.entries.associateWith { accent ->
            val seed = accent.seed?.toInt()
            when {
                seed != null -> seededColorScheme(seed, dark).primary
                dark -> dynamicDarkColorScheme(context).primary
                else -> dynamicLightColorScheme(context).primary
            }
        }
    }
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_palette)
            Text(stringResource(R.string.settings_accent), style = MaterialTheme.typography.bodyLarge)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp).selectableGroup(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AccentColor.entries.forEach { accent ->
                AccentSwatch(
                    color = swatches.getValue(accent),
                    name = stringResource(accent.label),
                    selected = accent == selected,
                    wallpaper = accent == AccentColor.WALLPAPER,
                    onClick = { onSelect(accent) },
                )
            }
        }
        Text(
            stringResource(if (selected == AccentColor.WALLPAPER || selected == null) R.string.settings_accent_hint_wallpaper else R.string.settings_accent_hint_fixed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** A round color sample; the chosen one gets a ring and a check mark. 48dp: a comfortable touch target. */
@Composable
private fun AccentSwatch(color: Color, name: String, selected: Boolean, wallpaper: Boolean, onClick: () -> Unit) {
    val ring by animateDpAsState(if (selected) 3.dp else 0.dp, Motion.snappy(), label = "ring")
    val onColor = if (color.luminance() > 0.5f) Color.Black else Color.White
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = name }
            .border(ring, MaterialTheme.colorScheme.onSurface, CircleShape)
            .padding(ring + 2.dp)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            selected -> Icon(painterResource(CoreUiR.drawable.ic_check), contentDescription = null, tint = onColor, modifier = Modifier.size(20.dp))
            // Tells "your wallpaper's color" apart from the fixed ones.
            wallpaper -> Icon(painterResource(CoreUiR.drawable.ic_palette), contentDescription = null, tint = onColor, modifier = Modifier.size(20.dp))
        }
    }
}

private val AccentColor.label: Int
    get() = when (this) {
        AccentColor.WALLPAPER -> R.string.settings_accent_wallpaper
        AccentColor.BLUE -> R.string.settings_accent_blue
        AccentColor.GREEN -> R.string.settings_accent_green
        AccentColor.PURPLE -> R.string.settings_accent_purple
        AccentColor.ORANGE -> R.string.settings_accent_orange
        AccentColor.PINK -> R.string.settings_accent_pink
    }

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.settings_theme_system
        ThemeMode.LIGHT -> R.string.settings_theme_light
        ThemeMode.DARK -> R.string.settings_theme_dark
        ThemeMode.BLACK -> R.string.settings_theme_black
    }

@Preview(showBackground = true)
@Composable
private fun SettingsPreview() {
    GalliumTheme {
        SettingsScreen(themeMode = ThemeMode.SYSTEM, onThemeMode = {}, onBack = {}, onPermissions = {})
    }
}
