package app.gallium.wallet.feature.access

import androidx.compose.foundation.layout.Column
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.theme.GalliumTheme

/**
 * "What this app can access": the few things the phone lets the wallet do, why, and whether each is on now.
 * A tap on a switchable one opens the system page where it can be changed. Re-reads on return from there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Bumped when the screen comes back to the front, so a change made in system settings shows at once.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    AccessContent(
        statusOf = { access -> AccessStatus.of(access, isGranted(context, access, refresh)) },
        onBack = onBack,
        onOpenSystemSettings = { openSystemSettings(context) },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccessContent(
    statusOf: (AppAccess) -> AccessStatus,
    onBack: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.access_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "intro") {
                Text(
                    stringResource(R.string.access_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "list") {
                ListGroup {
                    AppAccess.entries.forEach { access ->
                        val status = statusOf(access)
                        GroupedItem(
                            leading = { AccessIcon(access.icon) },
                            headline = { Text(stringResource(access.title)) },
                            // The status goes under the reason: next to it, a long word leaves the reason a narrow column.
                            supporting = {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(stringResource(access.why))
                                    Text(stringResource(status.label), style = MaterialTheme.typography.labelLarge, color = status.color())
                                }
                            },
                            // Only what the person can change leads somewhere.
                            onClick = if (access.permission != null) onOpenSystemSettings else null,
                        )
                    }
                }
            }
            item(key = "never") {
                Text(
                    stringResource(R.string.access_never),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private val AccessStatus.label: Int
    get() = when (this) {
        AccessStatus.ALWAYS_ON -> R.string.access_always_on
        AccessStatus.ALLOWED -> R.string.access_allowed
        AccessStatus.NOT_ALLOWED -> R.string.access_not_allowed
    }

@Composable
private fun AccessStatus.color() = when (this) {
    AccessStatus.NOT_ALLOWED -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> GalliumTheme.colors.success
}

@Composable
private fun AccessIcon(icon: Int) {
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

@Suppress("UNUSED_PARAMETER")
private fun isGranted(context: Context, access: AppAccess, refresh: Int): Boolean {
    val permission = access.permission ?: return true
    return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

private fun openSystemSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    // A phone without that page (rare) just stays here.
    runCatching { context.startActivity(intent) }
}

@Preview
@Composable
private fun AccessPreview() {
    GalliumTheme {
        AccessContent(
            statusOf = { if (it == AppAccess.NOTIFICATIONS) AccessStatus.NOT_ALLOWED else AccessStatus.of(it, true) },
            onBack = {},
            onOpenSystemSettings = {},
        )
    }
}
