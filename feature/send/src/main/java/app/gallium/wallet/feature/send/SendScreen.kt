package app.gallium.wallet.feature.send

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.scan.QrScanner
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.groupedAddress
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.LookAlikeCard
import app.gallium.wallet.core.ui.TransactionPreviewCard
import app.gallium.wallet.core.ui.TutorialHint
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendScreen(onClose: () -> Unit, viewModel: SendViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }
    val back = {
        when {
            scanning -> scanning = false
            !viewModel.onBack() -> onClose()
        }
    }
    BackHandler(enabled = step != SendStep.Sending) { back() }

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
    )
    val approval = viewModel.approval
    val approve: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { cipher ->
                authenticator.authenticate(cipher, approval::onBiometricAuthenticated, onCancel = {})
            }
        } else {
            approval.startPin()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // No title: each step's own heading says where you are.
                title = {},
                navigationIcon = {
                    if (step != SendStep.Sending && step !is SendStep.Done) {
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
                    )
                    is SendStep.Amount -> AmountStep(
                        step = s,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_amount) else null,
                        recipientName = contacts.firstOrNull { it.address == s.to }?.name,
                        onAsset = viewModel::onAssetSelected,
                        onChange = viewModel::onAmountChanged,
                        onMax = viewModel::onMax,
                        onContinue = viewModel::onAmountContinue,
                    )
                    is SendStep.Review -> ReviewStep(
                        step = s,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_review) else null,
                        networkName = viewModel.networkName,
                        owner = viewModel.owner,
                        biometrics = approval.biometricsEnabled,
                        onSend = approve,
                        onUsePin = approval::startPin,
                    )
                    SendStep.Sending -> Centered {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.send_sending), style = MaterialTheme.typography.bodyLarge)
                    }
                    is SendStep.Done -> DoneStep(
                        step = s,
                        onClose = onClose,
                        onSaveContact = viewModel::onSaveContact,
                        hint = if (tutorial) stringResource(R.string.send_tutorial_done) else null,
                    )
                    is SendStep.Failed -> FailedStep(step = s, onClose = onClose)
                }
            }
        }
    }
}

private fun sendKey(screen: Any): Any = if (screen is SigningApproval.State.Pin) "pin" else screen::class

private fun sendMotion(from: Any, to: Any): StepMotion = when {
    to == SendStep.Sending || to is SendStep.Done || to is SendStep.Failed -> StepMotion.Through
    sendOrder(to) >= sendOrder(from) -> StepMotion.Forward
    else -> StepMotion.Back
}

private fun sendOrder(screen: Any): Int = when (screen) {
    is SendStep.Recipient -> 0
    is SendStep.Amount -> 1
    is SendStep.Review -> 2
    else -> 3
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
    FilledTonalButton(onClick = onClick, modifier = modifier.height(48.dp)) {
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
) {
    val typed = (Eip55.check(step.text.trim()) as? Eip55.Result.Valid)?.address
    val savedAs = typed?.let { address -> contacts.firstOrNull { it.address == address }?.name }
    val context = LocalContext.current
    StepLayout(bottom = { BigButton(stringResource(R.string.send_continue), onContinue, enabled = step.canContinue) }) {
        hint?.let { TutorialHint(it) }
        Text(stringResource(R.string.send_to_title), style = MaterialTheme.typography.headlineSmall)
        val note = when (step.check) {
            RecipientCheck.BadFormat -> R.string.send_to_bad_format
            RecipientCheck.BadChecksum -> R.string.send_to_bad_checksum
            RecipientCheck.Unverified -> R.string.send_to_unverified
            RecipientCheck.Own -> R.string.send_to_own
            RecipientCheck.Empty, RecipientCheck.Ok -> null
        }
        val isError = step.check == RecipientCheck.BadChecksum ||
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
        step.scanNote?.let { note ->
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
) {
    StepLayout(
        bottom = {
            BigButton(
                stringResource(R.string.send_continue),
                onContinue,
                enabled = step.balance != null && step.text.isNotBlank(),
                busy = step.quoting,
            )
        },
    ) {
        hint?.let { TutorialHint(it) }
        RecipientChip(step.to, recipientName)
        Text(stringResource(R.string.send_amount_title), style = MaterialTheme.typography.headlineSmall)
        // Only when there's something to choose: most people hold just dollars.
        if (step.choices.size > 1) AssetChoice(step.choices, step.asset, enabled = !step.quoting, onAsset)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = groupTileColor(),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AmountField(step, onChange)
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
        if (step.asset == Asset.USYC) {
            Text(
                stringResource(R.string.send_usyc_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The amount as big centred digits with the currency sign, like a price tag rather than a form field. */
@Composable
private fun AmountField(step: SendStep.Amount, onChange: (String) -> Unit) {
    val prefix = AssetFormat.prefix(step.asset)
    val label = stringResource(
        when (step.asset) {
            Asset.USDC -> R.string.send_amount_label_usdc
            Asset.EURC -> R.string.send_amount_label_eurc
            Asset.USYC -> R.string.send_amount_label_usyc
        },
    )
    val color = if (step.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val faded = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val style = MaterialTheme.typography.displayMedium
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        prefix?.let { Text(it, style = style, color = if (step.text.isEmpty()) faded else color) }
        BasicTextField(
            value = step.text,
            onValueChange = onChange,
            modifier = Modifier
                .width(IntrinsicSize.Min)
                .widthIn(min = 2.dp)
                .semantics { contentDescription = label },
            textStyle = style.copy(color = color),
            singleLine = true,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            decorationBox = { field ->
                Box {
                    if (step.text.isEmpty()) Text("0", style = style, color = faded)
                    field()
                }
            },
        )
        if (prefix == null) {
            Spacer(Modifier.width(8.dp))
            Text(step.asset.symbol, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "To Anna" (or "To 0x7099…79c8") with the avatar: who the money goes to stays in sight while typing. */
@Composable
private fun RecipientChip(to: EvmAddress, name: String?) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Row(
            Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (name != null) {
                ContactAvatar(name, Modifier.size(32.dp), onTinted = true)
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Text(
                stringResource(R.string.send_to_chip, name ?: shortAddress(to)),
                style = MaterialTheme.typography.labelLarge,
                fontFamily = if (name == null) FontFamily.Monospace else null,
            )
        }
    }
}

@Composable
private fun AssetChoice(choices: List<Asset>, selected: Asset, enabled: Boolean, onAsset: (Asset) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        choices.forEachIndexed { index, asset ->
            SegmentedButton(
                selected = asset == selected,
                onClick = { onAsset(asset) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                icon = {},
            ) {
                Text(asset.symbol)
            }
        }
    }
}

private fun AmountError.message(): Int = when (this) {
    AmountError.NotANumber -> R.string.send_amount_not_a_number
    AmountError.Zero -> R.string.send_amount_zero
    AmountError.MoreThanBalance -> R.string.send_amount_too_much
    AmountError.NotEnoughForFee -> R.string.send_amount_fee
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
) {
    val amount = AssetFormat.amount(step.asset, step.amount)
    val failing = step.preview?.simulation?.dryRun is DryRun.Fails
    // Nothing to sign until the person has seen what the transaction will do.
    val ready = step.preview != null && !failing
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.send_confirm, amount), onSend, enabled = ready)
            if (biometrics && ready) {
                TextButton(onClick = onUsePin, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_use_pin))
                }
            }
        },
    ) {
        hint?.let { TutorialHint(it) }
        Text(stringResource(R.string.send_review_title), style = MaterialTheme.typography.headlineSmall)
        step.lookAlike?.let { LookAlikeCard(it) }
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
            GroupedItem(
                overline = { Text(stringResource(R.string.send_review_fee)) },
                headline = { Text(DollarFormat.fee(step.quote.expectedFee)) },
                supporting = { Text(stringResource(R.string.send_review_fee_paid)) },
            )
            GroupedItem(
                overline = { Text(stringResource(R.string.send_review_network)) },
                headline = { Text(networkName) },
            )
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

// --- Result ---

@Composable
internal fun DoneStep(step: SendStep.Done, onClose: () -> Unit, onSaveContact: (String) -> Unit = {}, hint: String? = null) {
    val context = LocalContext.current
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
            BigButton(stringResource(R.string.send_close), onClose)
            // In the tutorial the money went to the user's own address: nothing to save.
            if (step.recipientName == null && hint == null) {
                OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text(stringResource(R.string.send_save_contact))
                }
            }
            TextButton(onClick = { openUrl(context, step.result.explorerUrl) }) { Text(stringResource(R.string.send_view_explorer)) }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = GalliumTheme.colors.successContainer,
            content = GalliumTheme.colors.onSuccessContainer,
            title = stringResource(R.string.send_done_title, AssetFormat.amount(step.asset, step.amount)),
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
internal fun FailedStep(step: SendStep.Failed, onClose: () -> Unit) {
    val context = LocalContext.current
    StepLayout(
        centered = true,
        bottom = {
            BigButton(stringResource(R.string.send_try_again), onClose)
            step.result.explorerUrl?.let { url ->
                TextButton(onClick = { openUrl(context, url) }) { Text(stringResource(R.string.send_view_explorer)) }
            }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_error,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            title = stringResource(R.string.send_failed_title),
        ) {
            Text(
                stringResource(
                    when (step.result.reason) {
                        SendFailure.NotSent -> R.string.send_failed_not_sent
                        SendFailure.Reverted -> R.string.send_failed_reverted
                        SendFailure.Unknown -> R.string.send_failed_unknown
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
