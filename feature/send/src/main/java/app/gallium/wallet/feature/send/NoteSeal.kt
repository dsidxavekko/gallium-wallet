package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher

/** The recipient's public key for the note, once found (see [NoteRecipients]); it is only ever used for that recipient. */
internal class NoteSeal {
    private var key: ByteArray? = null
    private var keyOf: EvmAddress? = null

    fun hasKeyFor(to: EvmAddress): Boolean = keyOf == to && key != null

    fun keep(to: EvmAddress, found: ByteArray) {
        key = found
        keyOf = to
    }

    fun clear() {
        key = null
        keyOf = null
    }

    /** The data field for a note to [to] (null if there is no note or no key): the note, sealed for that address. */
    fun data(to: EvmAddress, note: String?): ByteArray? {
        val found = key?.takeIf { keyOf == to } ?: return null
        val text = note?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return NoteCipher.encrypt(text, found)
    }

    companion object {
        /** Cut to the limit by characters (an emoji is one), and no line breaks: it is one short line. */
        fun limit(text: String): String {
            val cleaned = text.replace(Regex("\\s+"), " ").trimStart()
            return if (cleaned.codePointCount(0, cleaned.length) > NoteCipher.MAX_CHARS) {
                cleaned.substring(0, cleaned.offsetByCodePoints(0, NoteCipher.MAX_CHARS))
            } else {
                cleaned
            }
        }
    }
}
