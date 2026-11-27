package app.gallium.wallet.core.nfc

/**
 * The one thing the phone shows to a phone held against it: a payment link (public address and amount, the same as the QR).
 * Empty by default. The Receive screen sets it while it is open and clears it when it goes away, so nothing is served otherwise.
 */
object NfcPayload {

    @Volatile
    private var file: ByteArray? = null

    /** Starts offering [uri]. Returns false (and offers nothing) if it can't be put in a tag. */
    fun offer(uri: String): Boolean {
        file = NdefUri.file(uri)
        return file != null
    }

    fun withdraw() {
        file = null
    }

    /** What a reader gets right now, or null when nothing is on offer. */
    fun current(): ByteArray? = file
}
