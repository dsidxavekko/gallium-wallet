package app.gallium.wallet.feature.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlikes
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.scan.PaymentQr
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AddressProblem { BadFormat, BadChecksum, AlreadySaved, NoAddressInCode, LooksLikeAnother }

/** The "Add contact" form. [nameProblem] is set after a save attempt. */
data class AddContact(
    val address: String = "",
    val name: String = "",
    val addressProblem: AddressProblem? = null,
    val nameProblem: SaveContact? = null,
    /** The address that was warned about as a look-alike: saving it again, unchanged, is the person's confirmation. */
    val warnedAbout: String? = null,
)

/** The contact being renamed (or deleted). */
data class EditContact(val contact: Contact, val problem: SaveContact? = null)

@HiltViewModel
class ContactsViewModel @Inject constructor(private val book: ContactBook) : ViewModel() {

    val contacts: StateFlow<List<Contact>> = book.contacts

    private val _adding = MutableStateFlow<AddContact?>(null)
    val adding: StateFlow<AddContact?> = _adding.asStateFlow()

    private val _editing = MutableStateFlow<EditContact?>(null)
    val editing: StateFlow<EditContact?> = _editing.asStateFlow()

    // --- Add ---

    fun startAdd() {
        _adding.value = AddContact()
    }

    fun cancelAdd() {
        _adding.value = null
    }

    fun onAddressChanged(text: String) = _adding.update { it?.copy(address = text, addressProblem = null) }

    fun onNameChanged(text: String) = _adding.update { it?.copy(name = text, nameProblem = null) }

    fun onScanned(text: String) {
        val address = PaymentQr.parse(text)?.address
        _adding.update {
            if (address == null) it?.copy(addressProblem = AddressProblem.NoAddressInCode) else it?.copy(address = address, addressProblem = null)
        }
    }

    fun saveNew() {
        val form = _adding.value ?: return
        val address = when (val check = Eip55.check(form.address.trim())) {
            Eip55.Result.BadFormat -> return _adding.update { it?.copy(addressProblem = AddressProblem.BadFormat) }
            Eip55.Result.BadChecksum -> return _adding.update { it?.copy(addressProblem = AddressProblem.BadChecksum) }
            is Eip55.Result.Valid -> check.address
        }
        if (book.nameOf(address) != null) return _adding.update { it?.copy(addressProblem = AddressProblem.AlreadySaved) }
        // Address poisoning: a contact is trusted in Send, so an address that imitates a saved one is shown once first.
        val imitates = book.contacts.value.any { LookAlikes.compare(address, KnownAddress(it.address, KnownAddress.Source.Contact(it.name))) != null }
        if (imitates && form.warnedAbout != address.checksummed) {
            return _adding.update { it?.copy(addressProblem = AddressProblem.LooksLikeAnother, warnedAbout = address.checksummed) }
        }
        viewModelScope.launch {
            when (val result = savingOrNull { book.save(form.name, address) }) {
                null -> Unit // not saved; the form stays open to try again
                SaveContact.Saved -> _adding.value = null
                else -> _adding.update { it?.copy(nameProblem = result) }
            }
        }
    }

    // --- Edit ---

    fun startEdit(contact: Contact) {
        _editing.value = EditContact(contact)
    }

    fun cancelEdit() {
        _editing.value = null
    }

    fun rename(name: String) {
        val edit = _editing.value ?: return
        viewModelScope.launch {
            // rename() (not save()) so a contact deleted meanwhile is not brought back under the new name.
            var stored = false
            val result = savingOrNull { book.rename(name, edit.contact.address).also { stored = true } }
            if (!stored) return@launch // not saved; the dialog stays open to try again
            when (result) {
                null, SaveContact.Saved -> _editing.value = null // renamed, or the contact is gone: nothing to edit
                else -> _editing.update { it?.copy(problem = result) }
            }
        }
    }

    fun delete() {
        val edit = _editing.value ?: return
        viewModelScope.launch {
            if (savingOrNull { book.remove(edit.contact.address) } != null) _editing.value = null
        }
    }
}
