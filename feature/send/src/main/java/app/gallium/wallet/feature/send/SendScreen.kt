package app.gallium.wallet.feature.send

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import app.gallium.wallet.core.ui.TransactionPreviewCard
import app.gallium.wallet.core.ui.shortAddress
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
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
                title = { Text(stringResource(R.string.send_title)) },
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
            val pin = approvalState as? SigningApproval.State.Pin
            if (pin != null) {
                PinApproval(
                    title = stringResource(R.string.send_pin_title),
                    entered = pin.entered,
                    length = PinRules.LENGTH,
                    wrongTriesLeft = (pin.message as? PinCheck.Wrong)?.freeAttemptsLeft,
                    lockedOut = pin.message is PinCheck.LockedOut,
                    onDigit = approval::onDigit,
                    onBackspace = approval::onBackspace,
                )
                return@Box
            }
            when (val s = step) {
                is SendStep.Recipient -> RecipientStep(
                    step = s,
                    contacts = contacts,
                    onContact = viewModel::onContactPicked,
                    onChange = viewModel::onRecipientChanged,
                    onScan = { scanning = true },
                    onContinue = viewModel::onRecipientContinue,
                )
                is SendStep.Amount -> AmountStep(
                    step = s,
                    onAsset = viewModel::onAssetSelected,
                    onChange = viewModel::onAmountChanged,
                    onMax = viewModel::onMax,
                    onContinue = viewModel::onAmountContinue,
                )
                is SendStep.Review -> ReviewStep(
                    step = s,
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
                is SendStep.Done -> DoneStep(step = s, onClose = onClose, onSaveContact = viewModel::onSaveContact)
                is SendStep.Failed -> FailedStep(step = s, onClose = onClose)
            }
        }
    }
}

@Composable
private fun StepColumn(bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
    }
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

@Composable
private fun BigButton(text: String, onClick: () -> Unit, enabled: Boolean = true, busy: Boolean = false) {
    Button(onClick = onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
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
) {
    val typed = (Eip55.check(step.text.trim()) as? Eip55.Result.Valid)?.address
    val savedAs = typed?.let { address -> contacts.firstOrNull { it.address == address }?.name }
    val context = LocalContext.current
    StepColumn(bottom = { BigButton(stringResource(R.string.send_continue), onContinue, enabled = step.canContinue) }) {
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
            OutlinedButton(onClick = { readClipboard(context)?.let(onChange) }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(stringResource(R.string.send_paste))
            }
            OutlinedButton(onClick = onScan, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(stringResource(R.string.send_scan))
            }
        }
        val matches = if (typed != null) emptyList() else filterContacts(contacts, step.text)
        if (matches.isNotEmpty()) {
            Text(stringResource(R.string.send_contacts), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                matches.forEach { contact ->
                    ListItem(
                        leadingContent = { ContactAvatar(contact.name) },
                        headlineContent = { Text(contact.name) },
                        supportingContent = { Text(shortAddress(contact.address), fontFamily = FontFamily.Monospace) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clip(MaterialTheme.shapes.medium).clickable { onContact(contact) },
                    )
                }
            }
        }
    }
}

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
) {
    StepColumn(
        bottom = {
            BigButton(
                stringResource(R.string.send_continue),
                onContinue,
                enabled = step.balance != null && step.text.isNotBlank(),
                busy = step.quoting,
            )
        },
    ) {
        Text(stringResource(R.string.send_amount_title), style = MaterialTheme.typography.headlineSmall)
        // Only when there's something to choose: most people hold just dollars.
        if (step.choices.size > 1) AssetChoice(step.choices, step.asset, enabled = !step.quoting, onAsset)
        val prefix = AssetFormat.prefix(step.asset)
        OutlinedTextField(
            value = step.text,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            label = {
                Text(
                    stringResource(
                        when (step.asset) {
                            Asset.USDC -> R.string.send_amount_label_usdc
                            Asset.EURC -> R.string.send_amount_label_eurc
                            Asset.USYC -> R.string.send_amount_label_usyc
                        },
                    ),
                )
            },
            prefix = prefix?.let { { Text(it) } },
            suffix = if (prefix == null) { { Text(step.asset.symbol) } } else null,
            textStyle = MaterialTheme.typography.headlineMedium,
            singleLine = true,
            isError = step.error != null,
            supportingText = step.error?.let { error -> { Text(stringResource(error.message())) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = step.balance?.let { stringResource(R.string.send_available, AssetFormat.balance(step.asset, it)) } ?: "…",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onMax, enabled = step.balance != null && !step.quoting) {
                Text(stringResource(R.string.send_max))
            }
        }
        if (step.asset == Asset.USYC) {
            Text(
                stringResource(R.string.send_usyc_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            shortAddress(step.to),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
) {
    val amount = AssetFormat.amount(step.asset, step.amount)
    val failing = step.preview?.simulation?.dryRun is DryRun.Fails
    StepColumn(
        bottom = {
            BigButton(stringResource(R.string.send_confirm, amount), onSend, enabled = !failing)
            if (biometrics && !failing) {
                TextButton(onClick = onUsePin, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.send_use_pin))
                }
            }
        },
    ) {
        Text(stringResource(R.string.send_review_title), style = MaterialTheme.typography.headlineSmall)
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The recipient, not quote.to: for EURC / USYC the transaction goes to the token contract.
                step.recipientName?.let { ReviewRow(stringResource(R.string.send_review_to), it) }
                ReviewRow(if (step.recipientName == null) stringResource(R.string.send_review_to) else stringResource(R.string.send_review_address), groupedAddress(step.recipient), monospace = true)
                HorizontalDivider()
                ReviewRow(stringResource(R.string.send_review_amount), amount)
                ReviewRow(stringResource(R.string.send_review_fee), DollarFormat.fee(step.quote.expectedFee))
                ReviewRow(stringResource(R.string.send_review_network), networkName)
            }
        }
        val preview = step.preview
        if (preview == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.send_checking), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            TransactionPreviewCard(preview, owner)
        }
        Text(
            stringResource(R.string.send_review_fee_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReviewRow(label: String, value: String, monospace: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
        )
    }
}

// --- Result ---

@Composable
internal fun DoneStep(step: SendStep.Done, onClose: () -> Unit, onSaveContact: (String) -> Unit = {}) {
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
    Centered {
        ResultIcon(CoreUiR.drawable.ic_check_circle, GalliumTheme.colors.success)
        Text(
            stringResource(R.string.send_done_title, AssetFormat.amount(step.asset, step.amount)),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.send_done_to, step.recipientName ?: shortAddress(step.to)),
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = if (step.recipientName == null) FontFamily.Monospace else null,
        )
        if (!step.result.confirmed) {
            Text(
                stringResource(R.string.send_done_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        BigButton(stringResource(R.string.send_close), onClose)
        if (step.recipientName == null) {
            OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(stringResource(R.string.send_save_contact))
            }
        }
        TextButton(onClick = { openUrl(context, step.result.explorerUrl) }) { Text(stringResource(R.string.send_view_explorer)) }
    }
}

@Composable
internal fun FailedStep(step: SendStep.Failed, onClose: () -> Unit) {
    val context = LocalContext.current
    Centered {
        ResultIcon(CoreUiR.drawable.ic_error, MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.send_failed_title), style = MaterialTheme.typography.headlineMedium)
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
        Spacer(Modifier.height(16.dp))
        BigButton(stringResource(R.string.send_try_again), onClose)
        step.result.explorerUrl?.let { url ->
            TextButton(onClick = { openUrl(context, url) }) { Text(stringResource(R.string.send_view_explorer)) }
        }
    }
}

/** Big status icon on the result screens; decorative, the title says the same. */
@Composable
private fun ResultIcon(@DrawableRes icon: Int, tint: Color) {
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(72.dp))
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
