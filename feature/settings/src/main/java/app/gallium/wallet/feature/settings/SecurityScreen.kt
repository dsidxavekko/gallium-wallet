package app.gallium.wallet.feature.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SecureWindow
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.pin.PinDots
import app.gallium.wallet.core.ui.pin.PinPad
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator

/** Settings → "PIN and fingerprint". */
@Composable
fun SecurityRoute(onBack: () -> Unit, viewModel: SecurityViewModel = hiltViewModel()) {
    var showDecoy by rememberSaveable { mutableStateOf(false) }
    if (showDecoy) {
        DecoyRoute(onBack = {
            showDecoy = false
            viewModel.refresh()
        })
        return
    }
    val step by viewModel.step.collectAsStateWithLifecycle()
    val back = { if (!viewModel.onBack()) onBack() }
    BackHandler { back() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.security_biometrics_prompt_title),
        cancelLabel = stringResource(R.string.security_biometrics_prompt_cancel),
    )
    if (step == SecurityStep.EnrollBiometrics) {
        LaunchedEffect(Unit) {
            viewModel.enrollCipher()?.let { cipher ->
                authenticator.authenticate(
                    cipher,
                    viewModel::onBiometricsConfirmed,
                    onCancel = viewModel::onBiometricsCancelled,
                    onUsePin = null,
                )
            }
        }
    }
    SecurityScreen(
        step = step,
        onBack = back,
        onChangePin = viewModel::onChangePin,
        onBiometricsSwitch = viewModel::onBiometricsSwitch,
        onDigit = viewModel::onDigit,
        onBackspace = viewModel::onBackspace,
        onDecoy = { showDecoy = true },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SecurityScreen(
    step: SecurityStep,
    onBack: () -> Unit,
    onChangePin: () -> Unit,
    onBiometricsSwitch: (Boolean) -> Unit,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDecoy: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (step is SecurityStep.Overview) Text(stringResource(R.string.security_title)) },
                navigationIcon = {
                    if (step != SecurityStep.Working) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (step) {
                is SecurityStep.Overview -> Overview(step, onChangePin, onBiometricsSwitch, onDecoy)
                is SecurityStep.CurrentPin -> PinApproval(
                    title = stringResource(
                        if (step.purpose == PinPurpose.ChangePin) R.string.security_current_pin else R.string.security_pin_for_biometrics,
                    ),
                    entered = step.entered,
                    length = PinRules.LENGTH,
                    wrongTriesLeft = step.wrongTriesLeft,
                    lockedOut = step.lockedOut,
                    onDigit = onDigit,
                    onBackspace = onBackspace,
                )
                is SecurityStep.NewPin -> SecureWindow {
                    NewPinPad(
                        title = stringResource(R.string.security_new_pin),
                        error = when {
                            step.weak -> stringResource(R.string.security_pin_weak)
                            step.mismatch -> stringResource(R.string.security_pin_mismatch)
                            step.taken -> stringResource(R.string.security_pin_taken)
                            step.paused -> stringResource(R.string.security_pin_paused)
                            else -> null
                        },
                        entered = step.entered,
                        onDigit = onDigit,
                        onBackspace = onBackspace,
                    )
                }
                is SecurityStep.ConfirmNewPin -> SecureWindow {
                    NewPinPad(stringResource(R.string.security_confirm_pin), null, step.entered, onDigit, onBackspace)
                }
                SecurityStep.EnrollBiometrics, SecurityStep.Working ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun Overview(
    step: SecurityStep.Overview,
    onChangePin: () -> Unit,
    onBiometricsSwitch: (Boolean) -> Unit,
    onDecoy: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        step.notice?.let { notice ->
            Text(
                stringResource(
                    when (notice) {
                        SecurityNotice.PinChanged -> R.string.security_notice_pin_changed
                        SecurityNotice.BiometricsOn -> R.string.security_notice_biometrics_on
                        SecurityNotice.BiometricsOff -> R.string.security_notice_biometrics_off
                        SecurityNotice.Failed -> R.string.security_notice_failed
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = if (notice == SecurityNotice.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
        ListGroup {
            GroupedItem(
                leading = { SecurityIcon(CoreUiR.drawable.ic_lock) },
                headline = { Text(stringResource(R.string.security_biometrics)) },
                supporting = {
                    Text(
                        stringResource(
                            when {
                                step.decoyExists -> R.string.security_biometrics_off_decoy
                                step.biometricsAvailable || step.biometricsOn -> R.string.security_biometrics_hint
                                step.biometricsBlocked -> R.string.security_biometrics_not_now
                                else -> R.string.security_biometrics_unavailable
                            },
                        ),
                    )
                },
                trailing = {
                    Switch(
                        checked = step.biometricsOn,
                        onCheckedChange = null,
                        enabled = !step.decoyExists && (step.biometricsOn || step.biometricsAvailable),
                    )
                },
                onClick = {
                    if (!step.decoyExists && (step.biometricsOn || step.biometricsAvailable)) onBiometricsSwitch(!step.biometricsOn)
                },
            )
            GroupedItem(
                leading = { SecurityIcon(CoreUiR.drawable.ic_key) },
                headline = { Text(stringResource(R.string.security_change_pin)) },
                supporting = { Text(stringResource(R.string.security_change_pin_hint)) },
                trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
                onClick = onChangePin,
            )
            if (step.decoyEntry) {
                GroupedItem(
                    leading = { SecurityIcon(CoreUiR.drawable.ic_shield) },
                    headline = { Text(stringResource(R.string.security_decoy)) },
                    supporting = {
                        Text(stringResource(if (step.decoyExists) R.string.security_decoy_hint_set else R.string.security_decoy_hint_none))
                    },
                    trailing = { Icon(painterResource(CoreUiR.drawable.ic_chevron_right), contentDescription = null) },
                    onClick = onDecoy,
                )
            }
        }
    }
}

@Composable
internal fun NewPinPad(title: String, error: String?, entered: Int, onDigit: (Char) -> Unit, onBackspace: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The empty first item and SpaceBetween centre the text above the keypad; a short window scrolls.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier)
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                PinDots(entered = entered, length = PinRules.LENGTH, error = error != null && entered == 0)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(16.dp))
                PinPad(onDigit = onDigit, onBackspace = onBackspace)
            }
        }
    }
}

@Composable
private fun SecurityIcon(icon: Int) {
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
