package app.gallium.wallet.core.chain.swap

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/**
 * The dynamic part of the Solidity ABI that [app.gallium.wallet.core.chain.Abi] leaves out: `bytes`, `bytes[]` and
 * tuples that contain them (head/tail encoding with offsets). Covered by ethers.js vectors in `SwapCallsTest`.
 */
object AbiEncoder {

    sealed interface Value {
        /** Dynamic values are written in the tail and referenced by an offset. */
        val dynamic: Boolean
    }

    /** Any single 32-byte value: address, uint, int, bool. */
    class Word(val bytes: ByteArray) : Value {
        init {
            require(bytes.size == Abi.WORD) { "A word is 32 bytes" }
        }

        override val dynamic get() = false
    }

    class Tuple(val items: List<Value>) : Value {
        constructor(vararg items: Value) : this(items.toList())

        override val dynamic get() = items.any { it.dynamic }
    }

    class Bytes(val data: ByteArray) : Value {
        override val dynamic get() = true
    }

    /** `bytes[]`. */
    class BytesArray(val items: List<ByteArray>) : Value {
        override val dynamic get() = true
    }

    fun uint(value: BigInteger): Value = Word(Abi.word(value))

    fun uint(value: Long): Value = uint(BigInteger.valueOf(value))

    fun address(value: EvmAddress): Value = Word(Abi.word(value))

    fun bool(value: Boolean): Value = Word(Abi.word(value))

    /** Encodes [values] as the arguments of a call or as one tuple (no selector). */
    fun encode(values: List<Value>): ByteArray {
        val headSize = values.sumOf { if (it.dynamic) Abi.WORD else staticSize(it) }
        var head = ByteArray(0)
        var tail = ByteArray(0)
        for (value in values) {
            if (value.dynamic) {
                head += Abi.word(BigInteger.valueOf((headSize + tail.size).toLong()))
                tail += body(value)
            } else {
                head += body(value)
            }
        }
        return head + tail
    }

    fun encode(vararg values: Value): ByteArray = encode(values.toList())

    private fun staticSize(value: Value): Int = when (value) {
        is Word -> Abi.WORD
        is Tuple -> value.items.sumOf(::staticSize)
        else -> error("Dynamic values have no static size")
    }

    private fun body(value: Value): ByteArray = when (value) {
        is Word -> value.bytes
        is Tuple -> encode(value.items)
        is Bytes -> Abi.word(BigInteger.valueOf(value.data.size.toLong())) + padded(value.data)
        is BytesArray -> Abi.word(BigInteger.valueOf(value.items.size.toLong())) + encode(value.items.map(::Bytes))
    }

    private fun padded(data: ByteArray): ByteArray {
        val rest = data.size % Abi.WORD
        return if (rest == 0) data else data + ByteArray(Abi.WORD - rest)
    }
}
