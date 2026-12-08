package app.gallium.wallet.feature.contacts

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.scan.QrScanner
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.ContactAvatar
import app.gallium.wallet.core.ui.ContactNameDialog
import app.gallium.wallet.core.ui.GroupedItem
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.motion.cascade
import app.gallium.wallet.core.ui.motion.rememberCascade
import app.gallium.wallet.core.ui.shortAddress

@Composable
fun ContactsRoute(onBack: () -> Unit, viewModel: ContactsViewModel = hiltViewModel()) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val adding by viewModel.adding.collectAsStateWithLifecycle()
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = adding != null || scanning) {
        if (scanning) scanning = false else viewModel.cancelAdd()
    }

    if (scanning) {
        QrScanner(onResult = { scanning = false; viewModel.onScanned(it) }, onCancel = { scanning = false })
        return
    }

    editing?.let { edit ->
        ContactNameDialog(
            address = edit.contact.address,
            initialName = edit.contact.name,
            error = edit.problem?.message(),
            onSave = viewModel::rename,
            onDismiss = viewModel::cancelEdit,
            onDelete = viewModel::delete,
        )
    }

    val form = adding
    if (form != null) {
        AddContactScreen(
            form = form,
            onBack = viewModel::cancelAdd,
            onAddress = viewModel::onAddressChanged,
            onName = viewModel::onNameChanged,
            onScan = { scanning = true },
            onSave = viewModel::saveNew,
        )
    } else {
        ContactsScreen(contacts, onBack = onBack, onAdd = viewModel::startAdd, onContact = viewModel::startEdit)
    }
}

@Composable
private fun SaveContact.message(): String? = when (this) {
    SaveContact.Saved -> null
    SaveContact.BadName -> stringResource(CoreUiR.string.contact_bad_name)
    is SaveContact.NameTaken -> stringResource(CoreUiR.string.contact_name_taken)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactsScreen(contacts: List<Contact>, onBack: () -> Unit, onAdd: () -> Unit, onContact: (Contact) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.contacts_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(painterResource(CoreUiR.drawable.ic_contacts), contentDescription = null) },
                text = { Text(stringResource(R.string.contacts_add)) },
            )
        },
    ) { padding ->
        if (contacts.isEmpty()) {
            Text(
                stringResource(R.string.contacts_empty),
                modifier = Modifier.padding(padding).padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            ) {
                item {
                    val cascade = rememberCascade()
                    ListGroup {
                        contacts.forEachIndexed { index, contact ->
                            GroupedItem(
                                modifier = Modifier.cascade(cascade, index),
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddContactScreen(
    form: AddContact,
    onBack: () -> Unit,
    onAddress: (String) -> Unit,
    onName: (String) -> Unit,
    onScan: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.contacts_add_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = form.address,
                    onValueChange = onAddress,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.contacts_address)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    isError = form.addressProblem != null,
                    supportingText = form.addressProblem?.let { problem -> { Text(stringResource(problem.message())) } },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                    ),
                    minLines = 2,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconTonalButton(
                        CoreUiR.drawable.ic_content_paste,
                        stringResource(R.string.contacts_paste),
                        onClick = { readClipboard(context)?.let(onAddress) },
                        modifier = Modifier.weight(1f),
                    )
                    IconTonalButton(CoreUiR.drawable.ic_qr_code_scanner, stringResource(R.string.contacts_scan), onClick = onScan, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    value = form.name,
                    onValueChange = onName,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.contacts_name)) },
                    singleLine = true,
                    isError = form.nameProblem != null,
                    supportingText = form.nameProblem?.message()?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                )
            }
            Spacer(Modifier.height(16.dp))
            BigButton(stringResource(R.string.contacts_save), onClick = onSave, enabled = form.address.isNotBlank() && form.name.isNotBlank())
        }
    }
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

private fun AddressProblem.message(): Int = when (this) {
    AddressProblem.BadFormat -> R.string.contacts_bad_format
    AddressProblem.BadChecksum -> R.string.contacts_bad_checksum
    AddressProblem.AlreadySaved -> R.string.contacts_already_saved
    AddressProblem.NoAddressInCode -> R.string.contacts_no_address
    AddressProblem.LooksLikeAnother -> R.string.contacts_looks_like_another
}

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}
