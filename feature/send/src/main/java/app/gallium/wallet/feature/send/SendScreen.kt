package app.gallium.wallet.feature.send

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.TestTransfer
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.scan.QrScanner
import app.gallium.wallet.core.crypto.NoteCipher
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.LookAlikeCard
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.TransactionPreviewCard
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.amount.AmountDisplay
import app.gallium.wallet.core.ui.amount.AmountKeys
import app.gallium.wallet.core.ui.feeText
import app.gallium.wallet.core.ui.amount.AssetChoice
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.NumberPad
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.data.Repeat
import app.gallium.wallet.core.ui.receipt.Receipt
import app.gallium.wallet.core.ui.receipt.ReceiptDialog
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
    // Always on: during "Sending…" Back must do nothing (the view model ignores it), not fall through and close Send.
    BackHandler { back() }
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
                        onSendLater = if (tutorial || s.isTest || s.note != null || !viewModel.scheduleAvailable) {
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
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        content = content,
    )
}

/** A tonal button with a leading icon (Paste, Scan QR). */
@Composable
private fun IconTonalButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }
}

// --- Recipient ---

@Composable
internal fun RecipientStep(
    step: SendStep.Recipient,
    onChange: (String) -> Unit,
    onScan: () -> Unit,
    onContinue: () -> Unit,
    contacts: List<Contact> = emptyList(),
    onContact: (Contact) -> Unit = {},
    onLookAlikeChecked: (Boolean) -> Unit = {},
    hint: String? = null,
    /** The server's opinion, or null when this build has no server (the check is then not offered at all). */
    serverCheck: ServerCheck? = null,
    onCheckAddress: () -> Unit = {},
    /** Opened from a payment link in another app: said plainly, since a link can come from anyone. */
    fromLink: Boolean = false,
) {
    val typed = (Eip55.check(step.text.trim()) as? Eip55.Result.Valid)?.address
    val savedAs = typed?.let { address -> contacts.firstOrNull { it.address == address }?.name }
    val context = LocalContext.current
    StepLayout(bottom = { BigButton(stringResource(R.string.send_continue), onContinue, enabled = step.canContinue) }) {
        hint?.let { TutorialHint(it) }
        if (fromLink) FromLinkNote()
        Text(stringResource(R.string.send_to_title), style = MaterialTheme.typography.headlineSmall)
        val note = when (step.check) {
            RecipientCheck.BadFormat -> R.string.send_to_bad_format
            RecipientCheck.BadChecksum -> R.string.send_to_bad_checksum
            RecipientCheck.Unverified -> R.string.send_to_unverified
            RecipientCheck.Own -> R.string.send_to_own
            RecipientCheck.ZeroAddress -> R.string.send_to_zero
            RecipientCheck.Empty, RecipientCheck.Ok -> null
        }
        val isError = step.check == RecipientCheck.BadChecksum || step.check == RecipientCheck.ZeroAddress ||
            (step.check == RecipientCheck.BadFormat && step.text.length >= ADDRESS_LENGTH)
        OutlinedTextField(
            value = step.text,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.send_to_label)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            isError = isError,
            supportingText = when {
                savedAs != null && step.check != RecipientCheck.BadChecksum -> { { Text(stringResource(R.string.send_to_saved_as, savedAs)) } }
                // A half-typed address (or a name being searched) isn't an error yet; say so only once it's full length.
                note == null || (step.check == RecipientCheck.BadFormat && step.text.length < ADDRESS_LENGTH) -> null
                else -> { { Text(stringResource(note)) } }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            minLines = 2,
        )
        // The warning grows in under the field, so the eye catches that something new appeared.
        AnimatedVisibility(step.lookAlike != null, enter = noteEnter, exit = noteExit) {
            val lookAlike = remember { mutableStateOf(step.lookAlike) }.apply { step.lookAlike?.let { value = it } }.value
            if (lookAlike != null) LookAlikeCard(lookAlike, checked = step.lookAlikeChecked, onCheckedChange = onLookAlikeChecked)
        }
        if (serverCheck != null && typed != null && step.check in setOf(RecipientCheck.Ok, RecipientCheck.Unverified)) {
            ServerCheckSection(serverCheck, typed, onCheckAddress)
        }
        step.scanNote?.let { ScanNoteText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconTonalButton(
                CoreUiR.drawable.ic_content_paste,
                stringResource(R.string.send_paste),
                onClick = { readClipboard(context)?.let(onChange) },
                modifier = Modifier.weight(1f),
            )
            IconTonalButton(CoreUiR.drawable.ic_qr_code_scanner, stringResource(R.string.send_scan), onClick = onScan, modifier = Modifier.weight(1f))
        }
        val matches = if (typed != null) emptyList() else filterContacts(contacts, step.text)
        if (matches.isNotEmpty()) {
            Column {
                SectionHeader(stringResource(R.string.send_contacts))
                ListGroup {
                    matches.forEach { contact ->
                        GroupedItem(
                            leading = { ContactAvatar(contact.name) },
                            headline = { Text(contact.name) },
                            supporting = { Text(shortAddress(contact.address), fontFamily = FontFamily.Monospace) },
                            onClick = { onContact(contact) },
                        )
                    }
                }
            }
        }
    }
}

/** "Filled in from a payment link": a link can be sent by anyone, so the address deserves a second look. */
@Composable
private fun FromLinkNote() {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            stringResource(R.string.send_from_link),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** A warning about the scanned code, in the error colour; shown on every step up to signing. */
@Composable
private fun ScanNoteText(note: ScanNote) {
    Text(
        when (note) {
            is ScanNote.OtherNetwork -> stringResource(R.string.send_scan_other_network, note.chainId)
            ScanNote.OtherToken -> stringResource(R.string.send_scan_other_token)
            ScanNote.NotAnAddress -> stringResource(R.string.send_scan_not_address)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

/** "Check this address": a button, then a coloured card with the server's one-line opinion. Advice only. */
@Composable
private fun ServerCheckSection(state: ServerCheck, typed: EvmAddress, onCheck: () -> Unit) {
    // A result belongs to one address: a different one in the field shows the button again.
    val shown = if (state is ServerCheck.Done && state.address != typed) ServerCheck.Idle else state
    when (shown) {
        ServerCheck.Idle -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.send_check_button)) }
            Text(
                stringResource(R.string.send_check_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ServerCheck.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.send_check_checking), style = MaterialTheme.typography.bodyMedium)
        }
        ServerCheck.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.send_check_failed), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onCheck) { Text(stringResource(R.string.send_check_retry)) }
        }
        is ServerCheck.Done -> {
            val colors = GalliumTheme.colors
            val (container, content) = when (shown.risk.level) {
                RiskLevel.Green -> colors.successContainer to colors.onSuccessContainer
                RiskLevel.Yellow -> colors.warningContainer to colors.onWarningContainer
                RiskLevel.Red -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
            }
            val title = when (shown.risk.level) {
                RiskLevel.Green -> R.string.send_check_green
                RiskLevel.Yellow -> R.string.send_check_yellow
                RiskLevel.Red -> R.string.send_check_red
            }
            val fallback = when (shown.risk.level) {
                RiskLevel.Green -> R.string.send_check_green_text
                RiskLevel.Yellow -> R.string.send_check_yellow_text
                RiskLevel.Red -> R.string.send_check_red_text
            }
            Surface(color = container, contentColor = content, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                    Text(shown.risk.summary?.takeIf { LocalConfiguration.current.locales[0].language == "en" } ?: stringResource(fallback), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.send_check_not_a_promise), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private val noteEnter = fadeIn(tween(Motion.MEDIUM)) + expandVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate))
private val noteExit = fadeOut(tween(Motion.SHORT)) + shrinkVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate))

/** Contacts matching what's typed: by name, or by address prefix ("0x58a5"). All of them when nothing is typed. */
internal fun filterContacts(contacts: List<Contact>, text: String): List<Contact> {
    val query = text.trim()
    if (query.isEmpty()) return contacts
    return if (query.startsWith("0x", ignoreCase = true)) {
        contacts.filter { it.address.checksummed.startsWith(query, ignoreCase = true) }
    } else {
        contacts.filter { it.name.contains(query, ignoreCase = true) }
    }
}

private const val ADDRESS_LENGTH = 42

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}

// --- Amount ---

@Composable
internal fun AmountStep(
    step: SendStep.Amount,
    onAsset: (Asset) -> Unit,
    onChange: (String) -> Unit,
    onMax: () -> Unit,
    onContinue: () -> Unit,
    recipientName: String? = null,
    hint: String? = null,
    onRecipient: () -> Unit = {},
    onNote: (String) -> Unit = {},
    onAddNote: () -> Unit = {},
) {
    val who = recipientName ?: shortAddress(step.to)
    val focusManager = LocalFocusManager.current
    // While the note is being written the system keyboard is up, so our own keypad makes room for it.
    var writingNote by remember { mutableStateOf(false) }
    StepLayout(
        bottom = {
            // Our own keypad: it stays in place under the amount, and can only type an amount.
            if (!writingNote) {
                NumberPad(
                    onKey = { onChange(AmountKeys.type(step.text, it)) },
                    onBackspace = { onChange(AmountKeys.backspace(step.text)) },
                    enabled = !step.quoting,
                    decimalPoint = true,
                    keyHeight = 56.dp,
                )
                Spacer(Modifier.height(8.dp))
            }
            BigButton(
                stringResource(R.string.send_continue),
                onContinue,
                enabled = step.balance != null && step.text.isNotBlank(),
                // A note already written waits for its recipient's key.
                busy = step.quoting || (step.noteAvailability == NoteAvailability.Checking && step.note.isNotBlank()),
            )
        },
    ) {
        hint?.let { TutorialHint(it) }
        RecipientChip(step.to, recipientName, onRecipient)
        step.scanNote?.let { ScanNoteText(it) }
        Text(stringResource(R.string.send_amount_title), style = MaterialTheme.typography.headlineSmall)
        // Only when there's something to choose: most people hold just dollars.
        if (step.choices.size > 1) AssetChoice(step.choices, step.asset, enabled = !step.quoting, onAsset)
        Surface(
            // Tapping the amount goes back to typing it.
            onClick = { focusManager.clearFocus() },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = groupTileColor(),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AmountDisplay(step.asset, step.text, isError = step.error != null)
                step.error?.let { error ->
                    Text(
                        stringResource(error.message()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = step.balance?.let { stringResource(R.string.send_available, AssetFormat.balance(step.asset, it)) } ?: "…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AssistChip(
                        onClick = onMax,
                        enabled = step.balance != null && !step.quoting,
                        label = { Text(stringResource(R.string.send_max)) },
                    )
                }
            }
        }
        NoteField(step, who, onNote = onNote, onAddNote = onAddNote, onFocus = { writingNote = it })
        if (step.asset == Asset.USYC) {
            Text(
                stringResource(R.string.send_usyc_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The note: "Add a note" first (only then is the recipient's key looked up), then a plain text field right under the
 * amount ("only Anna can read it"). For someone who can't get notes it says so, and where notes aren't possible at all
 * (own address, the tutorial) nothing is shown. A note already written stays in sight until it can be sent or is removed.
 */
@Composable
private fun NoteField(step: SendStep.Amount, who: String, onNote: (String) -> Unit, onAddNote: () -> Unit, onFocus: (Boolean) -> Unit) {
    // Set by the tap on "Add a note", so the field that follows opens ready for typing.
    var asked by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    when {
        step.canNote -> {
            LaunchedEffect(Unit) {
                if (asked) focusRequester.requestFocus()
                asked = false
            }
            OutlinedTextField(
                value = step.note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                label = { Text(stringResource(R.string.send_note_add)) },
                leadingIcon = { Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null) },
                trailingIcon = if (step.note.isNotEmpty()) {
                    {
                        IconButton(onClick = { onNote("") }) {
                            Icon(painterResource(CoreUiR.drawable.ic_remove_circle), contentDescription = stringResource(R.string.send_note_remove))
                        }
                    }
                } else {
                    null
                },
                supportingText = {
                    val count = step.note.codePointCount(0, step.note.length)
                    Text(
                        if (focused) stringResource(R.string.send_note_only_they_count, who, count, NoteCipher.MAX_CHARS)
                        else stringResource(R.string.send_note_only_they, who),
                    )
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
        }
        step.noteAvailability == NoteAvailability.Offered -> TextButton(
            onClick = {
                asked = true
                onAddNote()
            },
        ) {
            Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.send_note_add))
        }
        step.noteAvailability == NoteAvailability.Checking -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(step.note.ifBlank { stringResource(R.string.send_note_add) }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        step.noteAvailability == NoteAvailability.Failed -> Column {
            Text(stringResource(R.string.send_note_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(
                onClick = {
                    asked = true
                    onAddNote()
                },
            ) { Text(stringResource(R.string.send_note_retry)) }
        }
        step.noteAvailability == NoteAvailability.NotYet -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                Text(stringResource(R.string.send_note_not_yet), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.send_note_not_yet_why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (!step.canNote && step.noteAvailability != NoteAvailability.Checking && step.note.isNotBlank()) {
        Column {
            Text(step.note, style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { onNote("") }) { Text(stringResource(R.string.send_note_remove)) }
        }
    }
}

/**
 * "To Anna" (or "To 0x7099…79c8") with the avatar: who the money goes to stays in sight while typing.
 * An input chip, since it holds what the person entered on the step before; tapping it goes back there.
 */
@Composable
private fun RecipientChip(to: EvmAddress, name: String?, onClick: () -> Unit) {
    InputChip(
        selected = false,
        onClick = onClick,
        label = {
            Text(
                stringResource(R.string.send_to_chip, name ?: shortAddress(to)),
                fontFamily = if (name == null) FontFamily.Monospace else null,
            )
        },
        avatar = name?.let { { ContactAvatar(it, Modifier.size(InputChipDefaults.AvatarSize)) } },
    )
}

private fun AmountError.message(): Int = when (this) {
    AmountError.NotANumber -> R.string.send_amount_not_a_number
    AmountError.Zero -> R.string.send_amount_zero
    AmountError.MoreThanBalance -> R.string.send_amount_too_much
    AmountError.NotEnoughForFee -> R.string.send_amount_fee
    AmountError.NoteNotPossible -> R.string.send_note_blocked
    AmountError.NoUsdcForFee -> R.string.send_amount_no_usdc
    AmountError.Network -> R.string.send_amount_network
}

// --- Review ---

@Composable
internal fun ReviewStep(
    step: SendStep.Review,
    networkName: String,
    owner: EvmAddress,
    biometrics: Boolean,
    onSend: () -> Unit,
    onUsePin: () -> Unit,
    hint: String? = null,
    onTestFirst: () -> Unit = {},
    onSendLater: (() -> Unit)? = null,
    fromLink: Boolean = false,
) {
    // Every digit that will move: a "Max" with dust or a tiny requested amount is not rounded off here.
    val amount = AssetFormat.exact(step.asset, step.amount)
    val failing = step.preview?.simulation?.dryRun is DryRun.Fails
    // Nothing to sign until the person has seen what the transaction will do, nor while the test transfer is prepared.
    val ready = step.preview != null && !failing && !step.quoting
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.send_confirm, amount), onSend, enabled = ready)
            if (biometrics && ready) {
                TextButton(onClick = onUsePin, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_use_pin))
                }
            }
            if (onSendLater != null && ready) {
                TextButton(onClick = onSendLater, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_later))
                }
            }
        },
    ) {
        hint?.let { TutorialHint(it) }
        Text(
            stringResource(if (step.isTest) R.string.send_test_review_title else R.string.send_review_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (step.isTest) {
            Text(
                stringResource(R.string.send_test_review_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        step.lookAlike?.let { LookAlikeCard(it) }
        if (fromLink) FromLinkNote()
        step.scanNote?.let { ScanNoteText(it) }
        // The amount and the person first: the two things to get right.
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(amount, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    step.recipientName?.let { ContactAvatar(it, Modifier.size(32.dp), onTinted = true) }
                    Text(
                        stringResource(R.string.send_done_to, step.recipientName ?: shortAddress(step.recipient)),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = if (step.recipientName == null) FontFamily.Monospace else null,
                    )
                }
            }
        }
        ListGroup {
            // The recipient, not quote.to: for EURC / USYC the transaction goes to the token contract.
            GroupedItem(
                overline = { Text(stringResource(R.string.send_review_address)) },
                headline = { Text(groupedAddress(step.recipient), fontFamily = FontFamily.Monospace) },
            )
            step.note?.let { note ->
                GroupedItem(
                    leading = { Icon(painterResource(CoreUiR.drawable.ic_note), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    overline = { Text(stringResource(R.string.send_review_note)) },
                    headline = { Text(note) },
                    supporting = { Text(stringResource(R.string.send_review_note_private)) },
                )
            }
            DetailRows {
                DetailRow(
                    label = stringResource(R.string.send_review_fee),
                    // The likely fee, and the most the signed transaction allows when that can be more.
                    value = { Text(feeText(step.quote.expectedFee, step.quote.maxFee)) },
                    note = stringResource(R.string.send_review_fee_paid),
                    explain = TermIds.NETWORK_FEE,
                )
                DetailRow(label = stringResource(R.string.send_review_network), value = { Text(networkName) })
            }
        }
        if (step.testOffer && !step.isTest) {
            TestOfferCard(step, onTestFirst)
        }
        val preview = step.preview
        if (preview == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.send_checking), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            TransactionPreviewCard(preview, owner, showFee = false)
        }
    }
}

/** The second look at a big payment: the exact sum and the whole address. */
@Composable
internal fun BigPaymentDialog(review: SendStep.Review, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(CoreUiR.drawable.ic_warning), contentDescription = null) },
        title = { Text(stringResource(R.string.send_big_title, AssetFormat.exact(review.asset, review.amount))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.send_done_to, review.recipientName ?: shortAddress(review.recipient)), style = MaterialTheme.typography.titleMedium)
                Text(groupedAddress(review.recipient), fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.send_big_text))
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.send_big_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.send_big_back)) } },
    )
}

/** "First time sending here": offers a small test before the whole sum. */
@Composable
private fun TestOfferCard(step: SendStep.Review, onTestFirst: () -> Unit) {
    val test = AssetFormat.amount(step.asset, TestTransfer.amount(step.asset))
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.send_test_offer_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.send_test_offer_body, test), style = MaterialTheme.typography.bodyMedium)
            if (step.problem) {
                Text(
                    stringResource(R.string.send_test_offer_problem),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedButton(onClick = onTestFirst, enabled = !step.quoting, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (step.quoting) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.send_test_offer_button, test))
                }
            }
        }
    }
}

// --- Result ---

@Composable
internal fun DoneStep(
    step: SendStep.Done,
    onClose: () -> Unit,
    onSaveContact: (String) -> Unit = {},
    hint: String? = null,
    onSendRest: () -> Unit = {},
    onRemoveReminder: () -> Unit = {},
    /** Null when there is nothing to make a receipt of (yet). */
    receipt: Receipt? = null,
) {
    val context = LocalContext.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    if (sharing && receipt != null) ReceiptDialog(receipt, onDismiss = { sharing = false })
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming && step.recipientName == null) {
        ContactNameDialog(
            address = step.to,
            error = when (val problem = step.saveProblem) {
                null, SaveContact.Saved -> null
                SaveContact.BadName -> stringResource(CoreUiR.string.contact_bad_name)
                is SaveContact.NameTaken -> stringResource(CoreUiR.string.contact_name_taken)
            },
            onSave = onSaveContact,
            onDismiss = { naming = false },
        )
    }
    StepLayout(
        centered = true,
        bottom = {
            if (step.testSent) {
                BigButton(
                    text = step.rest?.let { stringResource(R.string.send_rest_button_amount, AssetFormat.amount(step.asset, it)) }
                        ?: stringResource(R.string.send_rest_button),
                    onClick = onSendRest,
                    busy = step.quotingRest,
                )
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.send_close))
                }
            } else {
                BigButton(stringResource(R.string.send_close), onClose)
            }
            // In the tutorial the money went to the user's own address: nothing to save.
            if (step.recipientName == null && hint == null) {
                OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.send_save_contact))
                }
            }
            if (receipt != null) {
                OutlinedButton(onClick = { sharing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(CoreUiR.string.receipt_share))
                }
            }
            TextButton(onClick = { openUrl(context, step.result.explorerUrl) }) { Text(stringResource(R.string.send_view_explorer)) }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
            title = stringResource(
                if (step.testSent) R.string.send_test_done_title else R.string.send_done_title,
                AssetFormat.exact(step.asset, step.amount),
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                step.recipientName?.let { ContactAvatar(it, Modifier.size(32.dp)) }
                Text(
                    stringResource(R.string.send_done_to, step.recipientName ?: shortAddress(step.to)),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = if (step.recipientName == null) FontFamily.Monospace else null,
                )
            }
        }
        hint?.let { TutorialHint(it) }
        if (step.testSent) {
            Text(
                stringResource(R.string.send_test_done_note),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            step.restError?.let {
                Text(
                    stringResource(it.message()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
        step.reminderLeft?.let { reminder ->
            // Sent differently from the reminder: it is still saved, and could be paid again by mistake.
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.send_reminder_left, AssetFormat.exact(reminder.asset, reminder.amount)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onRemoveReminder, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.send_reminder_remove))
                    }
                }
            }
        }
        if (!step.result.confirmed) {
            Text(
                stringResource(R.string.send_done_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun CountdownStep(step: SendStep.Countdown, onCancel: () -> Unit) {
    val total = Countdown.SECONDS
    // The ring runs down smoothly over the whole count, so it reaches empty just as the payment goes out.
    val progress = remember { Animatable(step.secondsLeft / total.toFloat()) }
    // Screenshots turn entrance animations off, so they show the start of the count.
    val animated = LocalEntranceAnimations.current
    LaunchedEffect(Unit) {
        if (animated) progress.animateTo(0f, tween(step.secondsLeft * 1_000, easing = LinearEasing))
    }
    val review = step.review
    StepLayout(
        centered = true,
        bottom = { BigButton(stringResource(R.string.send_countdown_cancel), onCancel) },
    ) {
        Box(Modifier.size(144.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.fillMaxSize(),
                strokeWidth = 8.dp,
                gapSize = 0.dp,
            )
            Text(
                step.secondsLeft.toString(),
                style = MaterialTheme.typography.displayLarge,
            )
        }
        Text(
            stringResource(R.string.send_countdown_title, AssetFormat.exact(review.asset, review.amount)),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.send_countdown_to, review.recipientName ?: shortAddress(review.recipient)),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.send_countdown_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun FailedStep(step: SendStep.Failed, onClose: () -> Unit) {
    val context = LocalContext.current
    StepLayout(
        centered = true,
        bottom = {
            val label = if (step.result.reason == SendFailure.Unknown) R.string.send_close else R.string.send_try_again
            BigButton(stringResource(label), onClose)
            step.result.explorerUrl?.let { url ->
                TextButton(onClick = { openUrl(context, url) }) { Text(stringResource(R.string.send_view_explorer)) }
            }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_error,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            // Not "Not sent" when that isn't known.
            title = stringResource(if (step.result.reason == SendFailure.Unknown) R.string.send_unknown_title else R.string.send_failed_title),
        ) {
            Text(
                stringResource(
                    when (step.result.reason) {
                        SendFailure.NotSent -> R.string.send_failed_not_sent
                        SendFailure.Reverted -> R.string.send_failed_reverted
                        SendFailure.Unknown -> if (step.interrupted) R.string.send_interrupted else R.string.send_failed_unknown
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}


@Preview(showBackground = true)
@Composable
private fun RecipientPreview() {
    GalliumTheme {
        RecipientStep(
            step = SendStep.Recipient("0x70997970C51812dc3A010C7d01b50e0d17dc79c8", RecipientCheck.BadChecksum),
            onChange = {},
            onScan = {},
            onContinue = {},
        )
    }
}
