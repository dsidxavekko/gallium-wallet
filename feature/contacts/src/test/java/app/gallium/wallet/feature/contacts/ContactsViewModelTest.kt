package app.gallium.wallet.feature.contacts

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.ContactRules
import app.gallium.wallet.core.data.SaveContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsViewModelTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    /** In-memory book with the same name rules as the real one. */
    private class Book(vararg initial: Contact) : ContactBook {
        override val contacts = MutableStateFlow(initial.toList())
        override suspend fun save(name: String, address: EvmAddress): SaveContact {
            val clean = ContactRules.clean(name) ?: return SaveContact.BadName
            contacts.value.firstOrNull { it.address != address && it.name.equals(clean, true) }?.let { return SaveContact.NameTaken(it.address) }
            contacts.value = contacts.value.filter { it.address != address } + Contact(clean, address)
            return SaveContact.Saved
        }
        override suspend fun remove(address: EvmAddress) { contacts.value = contacts.value.filter { it.address != address } }
        override suspend fun markUsed(address: EvmAddress) = Unit
    }

    @Test
    fun anAddressImitatingAContactIsWarnedAboutOnceThenSaved() {
        // Same first and last characters as Anna, different in the middle: the shape of an address-poisoning twin.
        val hex = anna.checksummed.substring(2).lowercase()
        val twin = EvmAddress.fromAnyCase("0x" + hex.take(6) + "0".repeat(hex.length - 12) + hex.takeLast(6))
        val vm = ContactsViewModel(Book(Contact("Anna", anna)))
        vm.startAdd()
        vm.onAddressChanged(twin.checksummed)
        vm.onNameChanged("Twin")
        vm.saveNew()
        assertEquals(AddressProblem.LooksLikeAnother, vm.adding.value?.addressProblem)
        assertEquals(1, vm.contacts.value.size)
        // Unchanged and saved again: the person has looked.
        vm.saveNew()
        assertNull(vm.adding.value)
        assertEquals(2, vm.contacts.value.size)
    }

    @Test
    fun renamingAContactDeletedMeanwhileDoesNotBringItBack() {
        val book = Book(Contact("Anna", anna))
        val vm = ContactsViewModel(book)
        vm.startEdit(Contact("Anna", anna))
        // Deleted from elsewhere (an earlier delete that finished first) while the rename dialog was open.
        kotlinx.coroutines.runBlocking { book.remove(anna) }
        vm.rename("Anna K")
        assertEquals(emptyList<Contact>(), vm.contacts.value)
        assertNull(vm.editing.value)
    }

    @Test
    fun renamesAContact() {
        val vm = ContactsViewModel(Book(Contact("Anna", anna)))
        vm.startEdit(Contact("Anna", anna))
        vm.rename("Anna K")
        assertEquals(listOf(Contact("Anna K", anna)), vm.contacts.value)
        assertNull(vm.editing.value)
    }

    @Test
    fun addsAContact() {
        val vm = ContactsViewModel(Book())
        vm.startAdd()
        vm.onAddressChanged(anna.checksummed)
        vm.onNameChanged("Anna")
        vm.saveNew()
        assertNull(vm.adding.value)
        assertEquals(listOf(Contact("Anna", anna)), vm.contacts.value)
    }

    @Test
    fun refusesATypoInTheAddress() {
        val vm = ContactsViewModel(Book())
        vm.startAdd()
        vm.onAddressChanged("0x70997970C51812dc3A010C7d01b50e0d17dc79c8") // last letter's case changed
        vm.onNameChanged("Anna")
        vm.saveNew()
        assertEquals(AddressProblem.BadChecksum, vm.adding.value?.addressProblem)
    }

    @Test
    fun refusesAnAddressThatIsAlreadySavedOrATakenName() {
        val vm = ContactsViewModel(Book(Contact("Anna", anna)))
        vm.startAdd()
        vm.onAddressChanged(anna.checksummed)
        vm.onNameChanged("Someone")
        vm.saveNew()
        assertEquals(AddressProblem.AlreadySaved, vm.adding.value?.addressProblem)

        vm.onAddressChanged(mom.checksummed)
        vm.onNameChanged("ANNA")
        vm.saveNew()
        assertEquals(SaveContact.NameTaken(anna), vm.adding.value?.nameProblem)
    }

    @Test
    fun scannedCodesFillTheAddress() {
        val vm = ContactsViewModel(Book())
        vm.startAdd()
        vm.onScanned("ethereum:${mom.checksummed}@5042002")
        assertEquals(mom.checksummed, vm.adding.value?.address)
        vm.onScanned("hello")
        assertEquals(AddressProblem.NoAddressInCode, vm.adding.value?.addressProblem)
    }

    @Test
    fun renamesAndDeletes() {
        val vm = ContactsViewModel(Book(Contact("Anna", anna)))
        vm.startEdit(vm.contacts.value.single())
        vm.rename("Anna K")
        assertNull(vm.editing.value)
        assertEquals("Anna K", vm.contacts.value.single().name)
        vm.startEdit(vm.contacts.value.single())
        vm.delete()
        assertEquals(emptyList<Contact>(), vm.contacts.value)
    }
}
