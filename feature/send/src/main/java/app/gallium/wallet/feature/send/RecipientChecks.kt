package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlike
import app.gallium.wallet.core.chain.LookAlikes
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import kotlinx.coroutines.flow.map

/** What the address field says about a typed, scanned or saved address. Reads contacts and history as they are at that moment. */
internal class RecipientChecks(
    private val owner: EvmAddress,
    private val contactBook: ContactBook,
    private val history: ActivityRepository,
) {
    fun step(text: String, scanNote: ScanNote? = null): SendStep.Recipient {
        val check = check(text)
        val address = (Eip55.check(text) as? Eip55.Result.Valid)?.address
        val lookAlike = if (address == null || check == RecipientCheck.Own) null else lookAlike(address)
        return SendStep.Recipient(text, check, scanNote, lookAlike)
    }

    /** Contacts, the own address and history: everything a poisoned address could be imitating. */
    fun lookAlike(address: EvmAddress): LookAlike? {
        val known = contactBook.contacts.value.map { KnownAddress(it.address, KnownAddress.Source.Contact(it.name)) } +
            KnownAddress(owner, KnownAddress.Source.Own) +
            history.state.value.knownFromHistory()
        return LookAlikes.find(address, known)
    }

    private fun check(text: String): RecipientCheck {
        if (text.isBlank()) return RecipientCheck.Empty
        return when (val result = Eip55.check(text)) {
            Eip55.Result.BadFormat -> RecipientCheck.BadFormat
            Eip55.Result.BadChecksum -> RecipientCheck.BadChecksum
            is Eip55.Result.Valid -> when {
                result.address.checksummed == ZERO_ADDRESS -> RecipientCheck.ZeroAddress
                result.address == owner -> RecipientCheck.Own
                !result.checksumVerified -> RecipientCheck.Unverified
                else -> RecipientCheck.Ok
            }
        }
    }

    private companion object {
        const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"
    }
}
