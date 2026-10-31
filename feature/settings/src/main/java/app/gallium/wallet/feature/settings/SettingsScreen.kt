package app.gallium.wallet.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

@Composable
fun SettingsRoute(onBack: () -> Unit, onPermissions: () -> Unit, onContacts: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    SettingsScreen(
        themeMode = themeMode,
        onThemeMode = viewModel::setThemeMode,
        onBack = onBack,
        onPermissions = onPermissions,
        onContacts = onContacts,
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
        Column(Modifier.fillMaxSize().padding(padding)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_contacts)) },
                supportingContent = { Text(stringResource(R.string.settings_contacts_hint)) },
                modifier = Modifier.clickable(onClick = onContacts),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_permissions)) },
                supportingContent = { Text(stringResource(R.string.settings_permissions_hint)) },
                modifier = Modifier.clickable(onClick = onPermissions),
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            ThemeChoice(themeMode, onThemeMode)
        }
    }
}

@Composable
private fun ThemeChoice(selected: ThemeMode?, onSelect: (ThemeMode) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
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
