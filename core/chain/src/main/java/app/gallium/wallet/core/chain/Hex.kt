package app.gallium.wallet.core.chain

/** "0x…" hex for JSON-RPC payloads. */
object Hex {
    private val FORMAT = Regex("^0x([0-9a-fA-F]{2})*$")

    fun encode(bytes: ByteArray): String = "0x" + bytes.joinToString("") { "%02x".format(it) }

    fun decode(text: String): ByteArray {
        require(FORMAT.matches(text)) { "Not hex data" }
        return ByteArray((text.length - 2) / 2) { text.substring(2 + it * 2, 4 + it * 2).toInt(16).toByte() }
    }
}
