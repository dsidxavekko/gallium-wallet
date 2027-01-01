package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress

/** What the person had entered when the system closed the app. */
internal class SendDraft(val to: EvmAddress, val text: String, val asset: Asset, val note: String, val scanNote: ScanNote?)

/**
 * Keeps an interrupted Send in the saved state: text the person typed, never anything signed. Also whether this screen's
 * payment was handed to the network or came to an end, so that it is never filled in a second time.
 */
internal class SendDrafts(private val savedState: SavedStateHandle) {

    /** The hash of a payment handed to the network, whose end isn't known yet. */
    val sentHash: String? get() = savedState[SENT_HASH]

    val finished: Boolean get() = savedState.get<Boolean>(FINISHED) == true

    /** From here on the payment may go out: if the app is closed, it must not come back as an unsent one. */
    fun markSent(hash: String) {
        savedState[SENT_HASH] = hash
        forget()
    }

    fun clearSent() {
        savedState.remove<String>(SENT_HASH)
    }

    /** Keeps what the person entered, so it survives the app being closed in the background. Plain text only. */
    fun save(step: SendStep) {
        when (step) {
            is SendStep.Amount -> write(step.to, step.text, step.asset, step.note, step.scanNote)
            // The test transfer's review doesn't replace the whole sum kept from the amount step.
            is SendStep.Review -> if (!step.isTest) {
                write(step.recipient, Asset.exactText(step.amount), step.asset, step.note.orEmpty(), step.scanNote)
            }
            is SendStep.Done, is SendStep.Failed, is SendStep.Scheduled -> {
                savedState[FINISHED] = true
                forget()
            }
            is SendStep.Recipient, is SendStep.Countdown, SendStep.Sending -> Unit
        }
    }

    fun restore(): SendDraft? {
        val to = savedState.get<String>(TO)?.let { (Eip55.check(it) as? Eip55.Result.Valid)?.address } ?: return null
        val asset = savedState.get<String>(ASSET)?.let { name -> Asset.entries.firstOrNull { it.name == name } } ?: return null
        val warning = savedState.get<String>(SCAN)?.let { saved ->
            if (saved == OTHER_TOKEN) ScanNote.OtherToken else saved.toLongOrNull()?.let(ScanNote::OtherNetwork)
        }
        return SendDraft(to, savedState.get<String>(TEXT).orEmpty(), asset, savedState.get<String>(NOTE).orEmpty(), warning)
    }

    private fun forget() = KEYS.forEach { savedState.remove<String>(it) }

    private fun write(to: EvmAddress, text: String, asset: Asset, note: String, scanNote: ScanNote?) {
        // A new unsent payment (the rest, after a test) is what should come back now.
        clearSent()
        savedState[SCAN] = when (scanNote) {
            is ScanNote.OtherNetwork -> scanNote.chainId.toString()
            ScanNote.OtherToken -> OTHER_TOKEN
            ScanNote.NotAnAddress, null -> null
        }
        savedState[TO] = to.checksummed
        savedState[TEXT] = text
        savedState[ASSET] = asset.name
        savedState[NOTE] = note
    }

    private companion object {
        const val TO = "draft_to"
        const val TEXT = "draft_text"
        const val ASSET = "draft_asset"
        const val NOTE = "draft_note"
        const val SCAN = "draft_scan"
        const val OTHER_TOKEN = "token"
        val KEYS = listOf(TO, TEXT, ASSET, NOTE, SCAN)
        const val SENT_HASH = "sent_hash"
        const val FINISHED = "finished"
    }
}
