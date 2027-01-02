package app.gallium.wallet.feature.send

import android.Manifest
import android.app.NotificationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.scan.QrScanner
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.data.Repeat
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendScreen(onClose: () -> Unit, viewModel: SendViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val serverCheck by viewModel.serverCheck.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(viewModel.startsWithScanner) }
    val back = {
        when {
            scanning -> scanning = false
            !viewModel.onBack() -> onClose()
        }
    }
    // Off only on the first step, where Back just leaves: the nav host then moves the screen with the finger. On every
    // other step it stays on: during "Sending…" Back must do nothing (the view model ignores it), not close Send.
    BackHandler(enabled = scanning || step !is SendStep.Recipient) { back() }
    // Leaving the app (or locking it) before the payment starts going out stops it: nothing goes out unseen. A system
    // sheet over the app doesn't stop the activity, and neither rotating the phone is leaving.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) viewModel.onLeftApp()
    }

    // "Send later": the day, then the time, then (if needed) the notification permission, then it is saved.
    val context = LocalContext.current
    var phase by rememberSaveable { mutableStateOf(SchedulePhase.None) }
    var pickedDate by rememberSaveable { mutableStateOf<Long?>(null) }
    var tooSoon by rememberSaveable { mutableStateOf(false) }
    var pickedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var waitingAt by rememberSaveable { mutableStateOf<Long?>(null) }
    // The repeat chosen for [waitingAt]: 0 none, -1 weekly, otherwise the day of the month.
    var waitingRepeat by rememberSaveable { mutableIntStateOf(0) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val repeat = if (waitingRepeat == 0) null else if (waitingRepeat < 0) Repeat.Weekly else Repeat.Monthly(waitingRepeat)
        waitingAt?.let { viewModel.onSchedule(it, remindersOn = granted, repeat = repeat) }
        waitingAt = null
    }
    val dialogNow = remember(phase) { System.currentTimeMillis() }
    when (phase) {
        SchedulePhase.Date -> ScheduleDateDialog(
            nowMillis = dialogNow,
            onPicked = { day ->
                pickedDate = day
                tooSoon = false
                phase = SchedulePhase.Time
            },
            onDismiss = { phase = SchedulePhase.None },
        )
        SchedulePhase.Time -> ScheduleTimeDialog(
            nowMillis = dialogNow,
            tooSoon = tooSoon,
            onPicked = { hour, minute ->
                val at = pickedDate?.let { ScheduleTime.combine(it, hour, minute, ZoneId.systemDefault(), System.currentTimeMillis()) }
                when {
                    at == null -> tooSoon = true
                    else -> {
                        pickedAt = at
                        phase = SchedulePhase.Repeat
                    }
                }
            },
            onBack = { phase = SchedulePhase.Date },
            onDismiss = { phase = SchedulePhase.None },
        )
        SchedulePhase.Repeat -> pickedAt?.let { at ->
            ScheduleRepeatDialog(
                day = remember(at) { Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).dayOfMonth },
                onPicked = { repeat ->
                    phase = SchedulePhase.None
                    // The reminder is a notification: ask first, but save the transfer whatever the answer.
                    if (context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                        viewModel.onSchedule(at, remindersOn = true, repeat = repeat)
                    } else {
                        waitingAt = at
                        waitingRepeat = when (repeat) {
                            null -> 0
                            Repeat.Weekly -> -1
                            is Repeat.Monthly -> repeat.day
                        }
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onBack = { phase = SchedulePhase.Time },
                onDismiss = { phase = SchedulePhase.None },
            )
        }
        SchedulePhase.None -> Unit
    }

    if (scanning) {
        QrScanner(
            onResult = {
                scanning = false
                viewModel.onScanned(it)
            },
            onCancel = { scanning = false },
        )
        return
    }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.send_biometrics_title),
        cancelLabel = stringResource(R.string.send_biometrics_cancel),
        confirmPayment = true,
    )
    val approval = viewModel.approval
    // A big payment is asked about once more; the answer then goes on to the way of approving that was tapped.
    var bigAsked by rememberSaveable { mutableStateOf(false) }
    var bigWithPin by rememberSaveable { mutableStateOf(false) }
    val approve: () -> Unit = approve@{
        if (!viewModel.onApprove(confirmed = true)) return@approve
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { cipher ->
                authenticator.authenticate(cipher, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin)
            }
        } else {
            approval.startPin()
        }
    }

    val review = step as? SendStep.Review
    if (bigAsked && review != null && review.big) {
        BigPaymentDialog(
            review,
            onConfirm = {
                bigAsked = false
                if (bigWithPin) {
                    if (viewModel.onApprove(confirmed = true)) approval.startPin()
                } else {
                    approve()
                }
            },
            onDismiss = { bigAsked = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // No title: each step's own heading says where you are.
                title = {},
                navigationIcon = {
                    if (step != SendStep.Sending && step !is SendStep.Done && step !is SendStep.Scheduled) {
                        IconButton(onClick = back) {
                            Icon(
                                painter = painterResource(CoreUiR.drawable.ic_arrow_back),
                                contentDescription = stringResource(CoreUiR.string.navigate_back),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        // Lift the bottom button above the keyboard while typing an address or amount.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            // The PIN pad is one more step of the flow: between Review and Sending.
            val screen: Any = approvalState as? SigningApproval.State.Pin ?: step
            StepTransition(screen, key = ::sendKey, motion = ::sendMotion) { current ->
                if (current is SigningApproval.State.Pin) {
                    val pin = current
                    PinApproval(
                        title = stringResource(R.string.send_pin_title),
                        entered = pin.entered,
                        length = PinRules.LENGTH,
                        wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
                        lockedOut = pin.message is PinCheck.LockedOut,
                        onDigit = approval::onDigit,
                        onBackspace = approval::onBackspace,
                    )
                    return@StepTransition
                }
                val tutorial = viewModel.tutorial
                when (val s = current as SendStep) {
                    is SendStep.Recipient -> RecipientStep(
                        step = s,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_recipient) else null,
                        contacts = contacts,
                        onContact = viewModel::onContactPicked,
                        onChange = viewModel::onRecipientChanged,
                        onScan = { scanning = true },
                        onContinue = viewModel::onRecipientContinue,
                        onLookAlikeChecked = viewModel::onLookAlikeChecked,
                        serverCheck = if (viewModel.serverCheckAvailable) serverCheck else null,
                        onCheckAddress = viewModel::onCheckAddress,
                        fromLink = viewModel.fromLink,
                    )
                    is SendStep.Amount -> AmountStep(
                        step = s,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_amount) else null,
                        recipientName = contacts.firstOrNull { it.address == s.to }?.name,
                        onAsset = viewModel::onAssetSelected,
                        onChange = viewModel::onAmountChanged,
                        onMax = viewModel::onMax,
                        onNote = viewModel::onNoteChanged,
                        onAddNote = viewModel::onAddNote,
                        onContinue = viewModel::onAmountContinue,
                        onRecipient = back,
                    )
                    is SendStep.Review -> ReviewStep(
                        step = s,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_review) else null,
                        networkName = viewModel.networkName,
                        owner = viewModel.owner,
                        biometrics = approval.biometricsEnabled,
                        onSend = {
                            if (s.big) {
                                bigWithPin = false
                                bigAsked = true
                            } else {
                                approve()
                            }
                        },
                        onUsePin = {
                            if (s.big) {
                                bigWithPin = true
                                bigAsked = true
                            } else if (viewModel.onApprove()) {
                                approval.startPin()
                            }
                        },
                        fromLink = viewModel.fromLink,
                        onTestFirst = viewModel::onSendTestFirst,
                        // Not for the small test transfer, and not in the tutorial (its steps are fixed).
                        // A note is sealed for one payment now; a reminder carries no note, so it isn't offered then.
                        onSendLater = if (tutorial || s.isTest || s.note != null) {
                            null
                        } else {
                            {
                                pickedDate = null
                                tooSoon = false
                                phase = SchedulePhase.Date
                            }
                        },
                    )
                    is SendStep.Countdown -> CountdownStep(step = s, onCancel = viewModel::onCancelCountdown)
                    SendStep.Sending -> Centered {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.send_sending), style = MaterialTheme.typography.bodyLarge)
                    }
                    is SendStep.Done -> DoneStep(
                        step = s,
                        onClose = onClose,
                        onSaveContact = viewModel::onSaveContact,
                        onSendRest = viewModel::onSendRest,
                        onRemoveReminder = viewModel::onRemoveReminder,
                        receipt = remember(s) { viewModel.receipt(s) },
                        hint = if (tutorial) stringResource(R.string.send_tutorial_done) else null,
                    )
                    is SendStep.Failed -> FailedStep(step = s, onClose = onClose)
                    is SendStep.Scheduled -> ScheduledStep(step = s, onClose = onClose)
                }
            }
        }
    }
}

private fun sendKey(screen: Any): Any = if (screen is SigningApproval.State.Pin) "pin" else screen::class

private fun sendMotion(from: Any, to: Any): StepMotion = when {
    // "Send the rest" after a test transfer: a new review, moving on.
    from is SendStep.Done && to is SendStep.Review -> StepMotion.Forward
    to == SendStep.Sending || to is SendStep.Countdown || to is SendStep.Done || to is SendStep.Failed || to is SendStep.Scheduled -> StepMotion.Through
    sendOrder(to) >= sendOrder(from) -> StepMotion.Forward
    else -> StepMotion.Back
}

private fun sendOrder(screen: Any): Int = when (screen) {
    is SendStep.Recipient -> 0
    is SendStep.Amount -> 1
    is SendStep.Review -> 2
    is SendStep.Countdown -> 3
    else -> 4
}

@Composable
internal fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        content = content,
    )
}
