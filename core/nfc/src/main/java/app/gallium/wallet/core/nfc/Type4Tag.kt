package app.gallium.wallet.core.nfc

/**
 * An NFC Forum Type 4 Tag, answered over ISO 7816 commands. Pure Kotlin so it can be tested on the JVM.
 *
 * A reader does four things: SELECT the NDEF application, SELECT the capability container (CC) and read it, SELECT the NDEF file
 * and read it. Only reading is possible (write access is "never"), and the content comes from [ndefFile], which returns null when
 * nothing is on offer: then the application is "not found" and the reader sees no tag at all.
 */
class Type4Tag(private val ndefFile: () -> ByteArray?) {

    private enum class Selected { NONE, CC, NDEF }

    private var applicationSelected = false
    private var selected = Selected.NONE
    /** The file as it was when the reader selected it, so one read sequence never sees two different messages. */
    private var snapshot: ByteArray? = null

    /** Forgets the session: the reader went away. */
    fun reset() {
        applicationSelected = false
        selected = Selected.NONE
        snapshot = null
    }

    /** The answer (data + status word) to one command APDU. Never throws, whatever the reader sends. */
    fun process(command: ByteArray): ByteArray {
        if (command.size < 4 || command[0] != CLA) return status(UNSUPPORTED)
        val ins = command[1].toInt() and 0xFF
        val p1 = command[2].toInt() and 0xFF
        val p2 = command[3].toInt() and 0xFF
        return when (ins) {
            INS_SELECT -> select(command, p1, p2)
            INS_READ_BINARY -> read(command, p1, p2)
            else -> status(UNSUPPORTED)
        }
    }

    private fun select(command: ByteArray, p1: Int, p2: Int): ByteArray {
        val data = body(command) ?: return status(WRONG_LENGTH)
        if (p1 == SELECT_BY_NAME) {
            if (!data.contentEquals(AID) || (p2 != 0x00 && p2 != 0x0C)) return status(NOT_FOUND)
            // Not on offer: behave as if the application didn't exist.
            if (ndefFile() == null) return status(NOT_FOUND)
            reset()
            applicationSelected = true
            return status(OK)
        }
        if (p1 != SELECT_BY_FILE_ID || !applicationSelected) return status(NOT_FOUND)
        if (data.size != 2) return status(WRONG_LENGTH)
        return when {
            data.contentEquals(CC_ID) -> { selected = Selected.CC; status(OK) }
            data.contentEquals(NDEF_ID) -> {
                val file = ndefFile() ?: return status(NOT_FOUND)
                snapshot = file
                selected = Selected.NDEF
                status(OK)
            }
            else -> status(NOT_FOUND)
        }
    }

    private fun read(command: ByteArray, p1: Int, p2: Int): ByteArray {
        // The offer was taken back (the Receive screen closed) while a reader was still reading: it gets nothing more.
        if (selected == Selected.NDEF && ndefFile() == null) {
            reset()
            return status(NOT_FOUND)
        }
        val file = when (selected) {
            Selected.CC -> CAPABILITY_CONTAINER
            Selected.NDEF -> snapshot
            Selected.NONE -> null
        } ?: return status(NOT_FOUND)
        if (command.size != 5) return status(WRONG_LENGTH)
        val offset = (p1 shl 8) or p2
        if (p1 and 0x80 != 0 || offset > file.size) return status(WRONG_OFFSET)
        val wanted = (command[4].toInt() and 0xFF).let { if (it == 0) 256 else it }
        val count = minOf(wanted, MAX_READ, file.size - offset)
        return file.copyOfRange(offset, offset + count) + status(OK)
    }

    /** The data field of a command APDU (CLA INS P1 P2 Lc data [Le]), or null if the lengths don't add up. */
    private fun body(command: ByteArray): ByteArray? {
        if (command.size < 5) return ByteArray(0)
        val lc = command[4].toInt() and 0xFF
        if (command.size != 5 + lc && command.size != 6 + lc) return null
        return command.copyOfRange(5, 5 + lc)
    }

    private fun status(word: Int) = byteArrayOf((word shr 8).toByte(), word.toByte())

    companion object {
        private const val CLA: Byte = 0x00
        private const val INS_SELECT = 0xA4
        private const val INS_READ_BINARY = 0xB0
        private const val SELECT_BY_NAME = 0x04
        private const val SELECT_BY_FILE_ID = 0x00

        private const val OK = 0x9000
        private const val WRONG_LENGTH = 0x6700
        private const val NOT_FOUND = 0x6A82
        private const val WRONG_OFFSET = 0x6B00
        private const val UNSUPPORTED = 0x6D00

        /** The largest piece returned for one read. */
        const val MAX_READ = 255

        /** The NFC Forum NDEF Tag application. */
        val AID = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)
        private val CC_ID = byteArrayOf(0xE1.toByte(), 0x03)
        private val NDEF_ID = byteArrayOf(0xE1.toByte(), 0x04)

        /** Capability container: version 2.0, read sizes 255, one NDEF file (E104) of up to 512 bytes, read-only. */
        private val CAPABILITY_CONTAINER = byteArrayOf(
            0x00, 0x0F, 0x20, 0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(),
            0x04, 0x06, 0xE1.toByte(), 0x04, 0x02, 0x00, 0x00, 0xFF.toByte(),
        )
    }
}
