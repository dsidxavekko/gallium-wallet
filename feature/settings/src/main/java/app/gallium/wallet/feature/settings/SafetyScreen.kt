package app.gallium.wallet.feature.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Settings → Safety check. [onAlerts] goes back to where the alert switches are. */
@Composable
fun SafetyRoute(
    onBack: () -> Unit,
    onPhraseCheck: () -> Unit,
    onPermissions: () -> Unit,
    onDriveCopy: () -> Unit,
    onSecurity: () -> Unit,
    onAlerts: () -> Unit,
    viewModel: SafetyViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        viewModel.look()
        onPauseOrDispose { }
    }
    SafetyScreen(
        items = items,
        onBack = onBack,
        onItem = { item ->
            when (item) {
                SafetyItem.PhraseCheck -> onPhraseCheck()
                SafetyItem.Permissions -> onPermissions()
                SafetyItem.DriveCopy -> onDriveCopy()
                SafetyItem.Fingerprint -> onSecurity()
                SafetyItem.Alerts -> onAlerts()
                SafetyItem.ScreenLock -> try {
                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    // A phone without that screen: nothing to open.
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SafetyScreen(items: List<Pair<SafetyItem, SafetyStatus>>?, onBack: () -> Unit, onItem: (SafetyItem) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.safety_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        if (items == null) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val attention = items.any { it.second == SafetyStatus.Attention }
            val settled = items.all { it.second == SafetyStatus.Good }
            Text(
                stringResource(if (attention) R.string.safety_attention else if (settled) R.string.safety_all_good else R.string.safety_looking),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            ListGroup {
                items.forEach { (item, status) ->
                    GroupedItem(
                        leading = { StatusIcon(status) },
                        headline = { Text(stringResource(item.title())) },
                        supporting = {
                            Text(
                                stringResource(
                                    when (status) {
                                        SafetyStatus.Good -> R.string.safety_good
                                        SafetyStatus.Checking -> R.string.safety_checking
                                        SafetyStatus.Unknown -> R.string.safety_unknown
                                        SafetyStatus.Attention -> item.advice()
                                    },
                                ),
                            )
                        },
                        trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
                        onClick = { onItem(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(status: SafetyStatus) = when (status) {
    SafetyStatus.Good -> Icon(painterResource(CoreUiR.drawable.ic_check_circle), contentDescription = null, tint = GalliumTheme.colors.success)
    SafetyStatus.Attention -> Icon(painterResource(CoreUiR.drawable.ic_warning), contentDescription = null, tint = GalliumTheme.colors.warning)
    SafetyStatus.Checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    SafetyStatus.Unknown -> Icon(painterResource(CoreUiR.drawable.ic_info), contentDescription = null)
}

private fun SafetyItem.title(): Int = when (this) {
    SafetyItem.PhraseCheck -> R.string.safety_phrase
    SafetyItem.ScreenLock -> R.string.safety_screen_lock
    SafetyItem.Permissions -> R.string.safety_permissions
    SafetyItem.DriveCopy -> R.string.safety_drive
    SafetyItem.Fingerprint -> R.string.safety_fingerprint
    SafetyItem.Alerts -> R.string.safety_alerts
}

private fun SafetyItem.advice(): Int = when (this) {
    SafetyItem.PhraseCheck -> R.string.safety_phrase_advice
    SafetyItem.ScreenLock -> R.string.safety_screen_lock_advice
    SafetyItem.Permissions -> R.string.safety_permissions_advice
    SafetyItem.DriveCopy -> R.string.safety_drive_advice
    SafetyItem.Fingerprint -> R.string.safety_fingerprint_advice
    SafetyItem.Alerts -> R.string.safety_alerts_advice
}
