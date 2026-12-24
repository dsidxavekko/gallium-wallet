package app.gallium.wallet.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade

/** The Tools tab: the helpers that are not part of everyday sending. */
@Composable
fun ToolsRoute(
    onCheckToken: () -> Unit,
    onTutorial: () -> Unit,
    onScheduled: () -> Unit,
    onGlossary: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val simpleMode by viewModel.simpleMode.collectAsStateWithLifecycle()
    val hasScheduled by viewModel.hasScheduled.collectAsStateWithLifecycle()
    ToolsScreen(
        simpleMode = simpleMode == true,
        onCheckToken = onCheckToken,
        onTutorial = if (viewModel.tutorialAvailable) onTutorial else null,
        onScheduled = onScheduled.takeUnless { viewModel.isDecoy },
        onGlossary = onGlossary,
        modifier = modifier,
        hasScheduled = hasScheduled,
    )
}

/** Token check, first transfer (test networks only: [onTutorial] is null elsewhere), scheduled transfers and the glossary. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolsScreen(
    simpleMode: Boolean,
    onCheckToken: () -> Unit,
    onTutorial: (() -> Unit)?,
    onScheduled: (() -> Unit)?,
    onGlossary: () -> Unit,
    modifier: Modifier = Modifier,
    hasScheduled: Boolean = false,
) {
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tools_title)) }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val cascade = rememberCascade()
            ListGroup {
                // Simple mode only simplifies what is shown: token check and scheduling are the advanced ones.
                // Scheduling stays listed while a transfer is waiting: its reminder would point nowhere otherwise.
                if (!simpleMode) SettingsLink(CoreUiR.drawable.ic_verified_user, R.string.settings_check_token, R.string.settings_check_token_hint, onCheckToken, Modifier.cascade(cascade, 0))
                onTutorial?.let { SettingsLink(CoreUiR.drawable.ic_lightbulb, R.string.settings_tutorial, R.string.settings_tutorial_hint, it, Modifier.cascade(cascade, 1)) }
                if (!simpleMode || hasScheduled) onScheduled?.let { SettingsLink(CoreUiR.drawable.ic_schedule, R.string.settings_scheduled, R.string.settings_scheduled_hint, it, Modifier.cascade(cascade, 2)) }
                SettingsLink(CoreUiR.drawable.ic_info, R.string.settings_glossary, R.string.settings_glossary_hint, onGlossary, Modifier.cascade(cascade, 3))
            }
        }
    }
}
