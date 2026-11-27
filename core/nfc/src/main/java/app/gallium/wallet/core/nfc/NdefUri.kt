package app.gallium.wallet.core.nfc

/** An NDEF message holding one URI record, wrapped as the file a Type 4 Tag serves (2-byte length, then the message). */
object NdefUri {

    /** The longest link we put in a tag: it keeps the record in the short form (payload length fits one byte). */
    const val MAX_URI_BYTES = 250

    /** The file for [uri], or null if it is empty, too long, or not plain printable ASCII (links we build are). */
    fun file(uri: String): ByteArray? {
        if (uri.isEmpty() || uri.length > MAX_URI_BYTES || uri.any { it.code !in 0x21..0x7E }) return null
        val text = uri.toByteArray(Charsets.US_ASCII)
        // Short well-known record: MB, ME, SR, TNF 1; type "U"; payload = prefix code 0 (none) + the URI.
        val payload = byteArrayOf(0x00) + text
        val message = byteArrayOf(0xD1.toByte(), 0x01, payload.size.toByte(), 'U'.code.toByte()) + payload
        return byteArrayOf((message.size shr 8).toByte(), message.size.toByte()) + message
    }
}
