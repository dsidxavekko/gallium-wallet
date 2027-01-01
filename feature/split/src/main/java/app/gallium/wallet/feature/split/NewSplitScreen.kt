package app.gallium.wallet.feature.split

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.SectionHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.amount.AmountDisplay
import app.gallium.wallet.core.ui.amount.AssetChoice
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.NumberPad
import app.gallium.wallet.core.ui.shortAddress
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization

/** Making a bill. [onCreated] gets the id of the saved bill; [onContacts] opens the address book. */
@Composable
fun NewSplitRoute(
    onClose: () -> Unit,
    onCreated: (String) -> Unit,
    onContacts: () -> Unit,
    viewModel: NewSplitViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val back = { if (!viewModel.onBack()) onClose() }
    BackHandler(enabled = state.step != NewSplitStep.Amount, onBack = back)
    NewSplitScreen(
        state = state,
        onBack = back,
        onKey = viewModel::onKey,
        onBackspace = viewModel::onBackspace,
        onAsset = viewModel::onAsset,
        onContinue = viewModel::onContinue,
        onToggle = viewModel::onToggle,
        onIncludeMe = viewModel::onIncludeMe,
        onTitle = viewModel::onTitle,
        onEditShare = viewModel::onEditShare,
        onConfirmShare = viewModel::onConfirmShare,
        onClearShare = viewModel::onClearShare,
        onContacts = onContacts,
        onCreate = { viewModel.onCreate(onCreated) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewSplitScreen(
    state: NewSplitState,
    onBack: () -> Unit = {},
    onKey: (Char) -> Unit = {},
    onBackspace: () -> Unit = {},
    onAsset: (Asset) -> Unit = {},
    onContinue: () -> Unit = {},
    onToggle: (EvmAddress) -> Unit = {},
    onIncludeMe: (Boolean) -> Unit = {},
    onEditShare: (EvmAddress) -> Unit = {},
    onConfirmShare: () -> Unit = {},
    onClearShare: () -> Unit = {},
    onContacts: () -> Unit = {},
    onCreate: () -> Unit = {},
    onTitle: (String) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.split_new)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            StepTransition(state.step, key = ::keyOf, motion = ::stepMotion) { step ->
                when (step) {
                    NewSplitStep.Amount -> AmountStep(state, onAsset, onKey, onBackspace, onContinue)
                    NewSplitStep.People -> PeopleStep(state, onToggle, onIncludeMe, onEditShare, onContacts, onCreate, onTitle)
                    is NewSplitStep.Share -> ShareStep(state, step, onKey, onBackspace, onConfirmShare, onClearShare)
                }
            }
        }
    }
}

private fun stepMotion(from: NewSplitStep, to: NewSplitStep): StepMotion =
    if (keyOf(to) >= keyOf(from)) StepMotion.Forward else StepMotion.Back

private fun keyOf(step: NewSplitStep): Int = when (step) {
    NewSplitStep.Amount -> 0
    NewSplitStep.People -> 1
    is NewSplitStep.Share -> 2
}

@Composable
private fun AmountStep(
    state: NewSplitState,
    onAsset: (Asset) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onContinue: () -> Unit,
) {
    StepLayout(
        bottom = {
            NumberPad(onKey = onKey, onBackspace = onBackspace, decimalPoint = true, keyHeight = 56.dp)
            Spacer(Modifier.height(8.dp))
            BigButton(stringResource(R.string.split_continue), onContinue, enabled = state.total != null)
        },
    ) {
        Text(stringResource(R.string.split_amount_question), style = MaterialTheme.typography.headlineSmall)
        // USYC can only be held by approved addresses, so friends can't be asked for it.
        AssetChoice(listOf(Asset.USDC, Asset.EURC), state.asset, enabled = true, onAsset = onAsset)
        AmountTile(state.asset, state.amountText)
    }
}

@Composable
private fun AmountTile(asset: Asset, text: String, isError: Boolean = false) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = groupTileColor()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
            AmountDisplay(asset, text, isError = isError)
        }
    }
}

@Composable
private fun PeopleStep(
    state: NewSplitState,
    onToggle: (EvmAddress) -> Unit,
    onIncludeMe: (Boolean) -> Unit,
    onEditShare: (EvmAddress) -> Unit,
    onContacts: () -> Unit,
    onCreate: () -> Unit,
    onTitle: (String) -> Unit,
) {
    val total = state.total ?: return
    val parts = state.parts
    StepLayout(
        bottom = {
            if (state.contacts.isNotEmpty()) {
                BigButton(stringResource(R.string.split_create), onCreate, enabled = parts != null, busy = state.saving)
            }
        },
    ) {
        Text(
            stringResource(R.string.split_people_question, AssetFormat.amount(state.asset, total)),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (state.contacts.isEmpty()) {
            Text(stringResource(R.string.split_no_contacts), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.split_no_contacts_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onContacts, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.split_add_contacts), style = MaterialTheme.typography.titleMedium)
            }
            return@StepLayout
        }
        OutlinedTextField(
            value = state.title,
            onValueChange = onTitle,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.split_bill_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        )
        ListGroup {
            GroupedItem(
                headline = { Text(stringResource(R.string.split_include_me)) },
                trailing = { Switch(checked = state.includeMe, onCheckedChange = null) },
                onClick = { onIncludeMe(!state.includeMe) },
            )
        }
        Column {
            SectionHeader(stringResource(R.string.split_friends))
            ListGroup {
                state.contacts.forEach { contact ->
                    val chosen = contact.address in state.chosen
                    val share = state.shareOf(contact.address)
                    GroupedItem(
                        leading = { ContactAvatar(contact.name) },
                        headline = { Text(contact.name) },
                        supporting = {
                            Text(
                                when {
                                    share == null -> shortAddress(contact.address)
                                    contact.address in state.custom ->
                                        stringResource(R.string.split_share_custom, AssetFormat.amount(state.asset, share))
                                    else -> AssetFormat.amount(state.asset, share)
                                },
                            )
                        },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (chosen) {
                                    val description = stringResource(R.string.split_change_description, contact.name)
                                    TextButton(
                                        onClick = { onEditShare(contact.address) },
                                        modifier = Modifier.semantics { contentDescription = description },
                                    ) {
                                        Text(stringResource(R.string.split_change))
                                    }
                                }
                                Checkbox(checked = chosen, onCheckedChange = null)
                            }
                        },
                        onClick = { onToggle(contact.address) },
                    )
                }
            }
        }
        when {
            parts != null -> ListGroup {
                DetailRows {
                    DetailRow(stringResource(R.string.split_my_part), { Text(AssetFormat.amount(state.asset, parts.mine)) })
                }
            }
            state.chosen.isEmpty() -> Text(
                stringResource(R.string.split_pick_someone),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text(
                stringResource(R.string.split_too_much),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ShareStep(
    state: NewSplitState,
    step: NewSplitStep.Share,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    onClear: () -> Unit,
) {
    val name = state.contacts.firstOrNull { it.address == step.person }?.name ?: shortAddress(step.person)
    val typed = state.asset.parse(step.text.removeSuffix("."))?.takeIf { !it.isZero }
    // Something is typed, but it can't be this friend's part.
    val tooMuch = typed != null && state.typedShare == null
    StepLayout(
        bottom = {
            NumberPad(onKey = onKey, onBackspace = onBackspace, decimalPoint = true, keyHeight = 56.dp)
            Spacer(Modifier.height(8.dp))
            BigButton(stringResource(R.string.split_share_done), onConfirm, enabled = state.typedShare != null)
            TextButton(onClick = onClear) { Text(stringResource(R.string.split_share_equal)) }
        },
    ) {
        Text(stringResource(R.string.split_share_question, name), style = MaterialTheme.typography.headlineSmall)
        AmountTile(state.asset, step.text, isError = tooMuch)
        if (tooMuch) {
            Text(
                stringResource(R.string.split_share_too_much),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
