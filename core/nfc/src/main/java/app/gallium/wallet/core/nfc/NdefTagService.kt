package app.gallium.wallet.core.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/** Answers a phone that reads this one as an NFC tag; the content is whatever [NfcPayload] offers (usually nothing). */
class NdefTagService : HostApduService() {

    private val tag = Type4Tag(NfcPayload::current)

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray = tag.process(commandApdu ?: ByteArray(0))

    override fun onDeactivated(reason: Int) = tag.reset()
}
