package app.gallium.wallet.core.crypto

import java.io.ByteArrayOutputStream
import java.math.BigInteger

/** Minimal RLP encoder — just enough to rebuild the bytes a transaction was signed over. */
internal object Rlp {
    fun bytes(value: ByteArray): ByteArray = when {
        value.size == 1 && (value[0].toInt() and 0xFF) < 0x80 -> value
        else -> prefix(value.size, 0x80) + value
    }

    /** Integers are minimal big-endian; zero is the empty string. */
    fun uint(value: BigInteger): ByteArray {
        require(value.signum() >= 0) { "RLP integers are unsigned" }
        if (value.signum() == 0) return bytes(ByteArray(0))
        val raw = value.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return bytes(raw)
    }

    /** A list of already-encoded items. */
    fun list(items: List<ByteArray>): ByteArray {
        val body = ByteArrayOutputStream().also { out -> items.forEach(out::write) }.toByteArray()
        return prefix(body.size, 0xC0) + body
    }

    private fun prefix(length: Int, base: Int): ByteArray {
        if (length < 56) return byteArrayOf((base + length).toByte())
        val size = BigInteger.valueOf(length.toLong()).toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return byteArrayOf((base + 55 + size.size).toByte()) + size
    }
}
