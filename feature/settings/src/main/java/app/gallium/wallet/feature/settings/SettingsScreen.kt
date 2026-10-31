package app.gallium.wallet.feature.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.GroupedTile
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onPermissions: () -> Unit,
    onContacts: () -> Unit,
    onTutorial: () -> Unit = {},
    onCheckToken: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val totalCurrency by viewModel.totalCurrency.collectAsStateWithLifecycle()
    SettingsScreen(
        themeMode = themeMode,
        onThemeMode = viewModel::setThemeMode,
        totalCurrency = totalCurrency,
        onTotalCurrency = viewModel::setTotalCurrency,
        onBack = onBack,
        onPermissions = onPermissions,
        onContacts = onContacts,
        onTutorial = if (viewModel.tutorialAvailable) onTutorial else null,
        onCheckToken = onCheckToken,
    )
}

/** Settings list. Biometrics and network switches join here as their features land. */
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
    onTutorial: (() -> Unit)? = null,
    onCheckToken: () -> Unit = {},
) {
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
            SectionHeader(stringResource(R.string.settings_section_wallet))
            ListGroup {
                SettingsLink(CoreUiR.drawable.ic_contacts, R.string.settings_contacts, R.string.settings_contacts_hint, onContacts)
                SettingsLink(CoreUiR.drawable.ic_shield, R.string.settings_permissions, R.string.settings_permissions_hint, onPermissions)
                SettingsLink(CoreUiR.drawable.ic_verified_user, R.string.settings_check_token, R.string.settings_check_token_hint, onCheckToken)
                onTutorial?.let { SettingsLink(CoreUiR.drawable.ic_lightbulb, R.string.settings_tutorial, R.string.settings_tutorial_hint, it) }
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader(stringResource(R.string.settings_section_appearance))
            ListGroup {
                GroupedTile { ThemeChoice(themeMode, onThemeMode) }
                GroupedTile { CurrencyChoice(totalCurrency, onTotalCurrency) }
            }
        }
    }
}

/** A row that opens another screen: icon, title, one-line hint, chevron. */
@Composable
private fun SettingsLink(@DrawableRes icon: Int, title: Int, hint: Int, onClick: () -> Unit) {
    GroupedItem(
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

/** Which currency the total on Home is shown in. Only the display changes: balances and payments stay as they are. */
@Composable
private fun CurrencyChoice(selected: Fiat?, onSelect: (Fiat) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_currency_exchange)
            Text(stringResource(R.string.settings_currency), style = MaterialTheme.typography.bodyLarge)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Fiat.entries.forEachIndexed { index, currency ->
                SegmentedButton(
                    selected = currency == selected,
                    onClick = { onSelect(currency) },
                    shape = SegmentedButtonDefaults.itemShape(index, Fiat.entries.size),
                    icon = {},
                ) {
                    Text(stringResource(currency.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(
            stringResource(R.string.settings_currency_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private val Fiat.label: Int
    get() = when (this) {
        Fiat.USD -> R.string.settings_currency_usd
        Fiat.EUR -> R.string.settings_currency_eur
    }

@Composable
private fun ThemeChoice(selected: ThemeMode?, onSelect: (ThemeMode) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsIcon(CoreUiR.drawable.ic_palette)
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyLarge)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                    // Room for the label on narrow phones: the check mark only shows on the chosen one anyway.
                    icon = {},
                ) {
                    Text(stringResource(mode.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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
