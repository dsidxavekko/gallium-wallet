package app.gallium.wallet.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.ui.feeText
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BadgeIcon
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ExplainLink
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** Settings → "Receive notes": lets this wallet get payment notes by making its key readable (see [NotesViewModel]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(onClose: () -> Unit, viewModel: NotesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val approval = viewModel.approval
    val back = { if (!viewModel.onBack()) onClose() }
    BackHandler { back() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.notes_biometrics_title),
        cancelLabel = stringResource(R.string.notes_biometrics_cancel),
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
                title = { Text(stringResource(R.string.notes_title)) },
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
                    title = stringResource(R.string.notes_pin_title),
                    entered = pin.entered,
                    length = PinRules.LENGTH,
                    wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
                    lockedOut = pin.message is PinCheck.LockedOut,
                    onDigit = approval::onDigit,
                    onBackspace = approval::onBackspace,
                )
                return@Box
            }
            NotesContent(state, networkName = viewModel.network.name, onTurnOn = viewModel::onTurnOn, onCheck = viewModel::check, onConfirm = approve)
        }
    }
}

@Composable
internal fun NotesContent(
    state: NotesState,
    networkName: String,
    onTurnOn: () -> Unit,
    onCheck: () -> Unit,
    onConfirm: () -> Unit,
) {
    when (state) {
        NotesState.Checking -> Busy(stringResource(R.string.notes_checking))
        NotesState.Working -> Busy(stringResource(R.string.notes_working))
        NotesState.Unavailable -> Centered { Text(stringResource(R.string.notes_unavailable, networkName), textAlign = TextAlign.Center) }
        NotesState.On -> StepLayout(centered = true) {
            BadgeIcon(CoreUiR.drawable.ic_check, GalliumTheme.colors.successContainer, GalliumTheme.colors.onSuccessContainer)
            Text(stringResource(R.string.notes_on_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.notes_on_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        is NotesState.Off -> StepLayout(
            bottom = {
                if (state.couldNotCheck) {
                    BigButton(stringResource(R.string.notes_try_again), onClick = onCheck)
                } else {
                    BigButton(stringResource(R.string.notes_turn_on), onClick = onTurnOn)
                }
            },
        ) {
            Text(stringResource(R.string.notes_off_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.notes_off_body), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.notes_off_cost),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ExplainLink(TermIds.PAYMENT_NOTE, Modifier.offset(x = (-12).dp))
            when {
                state.couldNotCheck -> Problem(stringResource(R.string.notes_could_not_check))
                state.failure != null -> Problem(
                    stringResource(
                        when (state.failure) {
                            SendFailure.NotSent -> R.string.notes_failed_not_sent
                            SendFailure.Reverted -> R.string.notes_failed_reverted
                            SendFailure.Unknown -> R.string.notes_failed_unknown
                        },
                    ),
                )
            }
            if (state.failure == SendFailure.Unknown) {
                TextButton(onClick = onCheck) { Text(stringResource(R.string.notes_try_again)) }
            }
        }
        is NotesState.Confirm -> StepLayout(
            bottom = { BigButton(stringResource(R.string.notes_confirm_button), onClick = onConfirm, enabled = state.quote != null && state.problem == null) },
        ) {
            Text(stringResource(R.string.notes_confirm_title), style = MaterialTheme.typography.headlineSmall)
            when {
                state.problem == NotesProblem.NotEnoughForFee -> Problem(stringResource(R.string.notes_not_enough))
                state.problem == NotesProblem.Network -> Problem(stringResource(R.string.notes_network_error))
                state.quote != null -> {
                    Text(stringResource(R.string.notes_confirm_body), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.notes_confirm_fee, feeText(state.quote.expectedFee, state.quote.maxFee)),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.notes_pricing))
                }
            }
        }
    }
}

@Composable
private fun Problem(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)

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
