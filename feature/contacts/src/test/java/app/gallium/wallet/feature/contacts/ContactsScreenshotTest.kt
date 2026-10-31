package app.gallium.wallet.feature.contacts

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ContactsScreenshotTest {

    private val contacts = listOf(
        Contact("Anna", EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")),
        Contact("Mom", EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")),
    )

    @Test fun list() = captureThemes("contacts_list") { ContactsScreen(contacts, onBack = {}, onAdd = {}, onContact = {}) }

    @Test fun empty() = captureThemes("contacts_empty") { ContactsScreen(emptyList(), onBack = {}, onAdd = {}, onContact = {}) }

    @Test
    fun addWithATypo() = captureThemes("contacts_add_bad_checksum") {
        AddContactScreen(
            form = AddContact("0x70997970C51812dc3A010C7d01b50e0d17dc79c8", "Anna", addressProblem = AddressProblem.BadChecksum),
            onBack = {},
            onAddress = {},
            onName = {},
            onScan = {},
            onSave = {},
        )
    }
}
