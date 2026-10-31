package app.gallium.wallet.core.crypto

/**
 * Keccak-256 as used by Ethereum (original Keccak padding 0x01, not SHA3's 0x06).
 * Pure Kotlin so address checksums work without the native library (and in JVM tests).
 * Checked against ethers.js vectors and, on device, against Trust Wallet Core.
 */
object Keccak256 {
    private const val RATE = 136
    private const val ROUNDS = 24

    private val RC = ulongArrayOf(
        0x0000000000000001uL, 0x0000000000008082uL, 0x800000000000808AuL, 0x8000000080008000uL,
        0x000000000000808BuL, 0x0000000080000001uL, 0x8000000080008081uL, 0x8000000000008009uL,
        0x000000000000008AuL, 0x0000000000000088uL, 0x0000000080008009uL, 0x000000008000000AuL,
        0x000000008000808BuL, 0x800000000000008BuL, 0x8000000000008089uL, 0x8000000000008003uL,
        0x8000000000008002uL, 0x8000000000000080uL, 0x000000000000800AuL, 0x800000008000000AuL,
        0x8000000080008081uL, 0x8000000000008080uL, 0x0000000080000001uL, 0x8000000080008008uL,
    ).map { it.toLong() }.toLongArray()

    private val ROTATIONS = intArrayOf(1, 3, 6, 10, 15, 21, 28, 36, 45, 55, 2, 14, 27, 41, 56, 8, 25, 43, 62, 18, 39, 61, 20, 44)
    private val PI_LANES = intArrayOf(10, 7, 11, 17, 18, 3, 5, 16, 8, 21, 24, 4, 15, 23, 19, 13, 12, 2, 20, 14, 22, 9, 6, 1)

    fun hash(input: ByteArray): ByteArray {
        val state = LongArray(25)
        var offset = 0
        while (input.size - offset >= RATE) {
            absorb(state, input, offset)
            offset += RATE
        }
        val last = ByteArray(RATE)
        input.copyInto(last, 0, offset, input.size)
        last[input.size - offset] = (last[input.size - offset].toInt() xor 0x01).toByte()
        last[RATE - 1] = (last[RATE - 1].toInt() xor 0x80).toByte()
        absorb(state, last, 0)

        val out = ByteArray(32)
        for (i in 0 until 32) out[i] = (state[i / 8] ushr (8 * (i % 8))).toByte()
        return out
    }

    private fun absorb(state: LongArray, block: ByteArray, offset: Int) {
        for (lane in 0 until RATE / 8) {
            var value = 0L
            for (b in 0 until 8) value = value or ((block[offset + lane * 8 + b].toLong() and 0xFF) shl (8 * b))
            state[lane] = state[lane] xor value
        }
        permute(state)
    }

    private fun permute(st: LongArray) {
        val bc = LongArray(5)
        for (round in 0 until ROUNDS) {
            // θ
            for (i in 0 until 5) bc[i] = st[i] xor st[i + 5] xor st[i + 10] xor st[i + 15] xor st[i + 20]
            for (i in 0 until 5) {
                val t = bc[(i + 4) % 5] xor java.lang.Long.rotateLeft(bc[(i + 1) % 5], 1)
                for (j in 0 until 25 step 5) st[j + i] = st[j + i] xor t
            }
            // ρ and π
            var t = st[1]
            for (i in 0 until 24) {
                val j = PI_LANES[i]
                val saved = st[j]
                st[j] = java.lang.Long.rotateLeft(t, ROTATIONS[i])
                t = saved
            }
            // χ
            for (j in 0 until 25 step 5) {
                for (i in 0 until 5) bc[i] = st[j + i]
                for (i in 0 until 5) st[j + i] = st[j + i] xor (bc[(i + 1) % 5].inv() and bc[(i + 2) % 5])
            }
            // ι
            st[0] = st[0] xor RC[round]
        }
    }
}
