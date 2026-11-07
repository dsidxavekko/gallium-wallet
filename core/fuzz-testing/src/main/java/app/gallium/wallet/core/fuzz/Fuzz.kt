package app.gallium.wallet.core.fuzz

import java.math.BigInteger
import kotlin.random.Random

/**
 * Tiny deterministic fuzzer. Every run uses the same seeds, so a failure on CI is a failure on a laptop,
 * and the message names the seed that reproduces it. Set the `FUZZ_ITERATIONS` environment variable to
 * run each test much longer than the default (e.g. `FUZZ_ITERATIONS=200000 ./gradlew ... --rerun-tasks`).
 *
 * The parsers under test read data nobody on the phone controls: QR codes, payment links, explorer and RPC
 * answers, token contracts. Whatever such data says, they must not crash, hang or accept nonsense.
 */
object Fuzz {
    private const val BASE_SEED = 20_261_107L

    /** [default] unless `FUZZ_ITERATIONS` asks for more (or fewer). */
    fun iterations(default: Int): Int = System.getenv("FUZZ_ITERATIONS")?.toIntOrNull()?.takeIf { it > 0 } ?: default

    /**
     * Calls [block] [iterations] times, each with its own seeded [Random]. Any failure is rethrown with the
     * iteration and seed, so it can be replayed with `Random(seed)`.
     */
    fun run(name: String, iterations: Int = iterations(2_000), block: (Random) -> Unit) {
        for (i in 0 until iterations) {
            val seed = BASE_SEED + i + name.hashCode() * 31L
            try {
                block(Random(seed))
            } catch (e: Throwable) {
                throw AssertionError("Fuzz '$name' failed on iteration $i (replay with Random($seed)): $e", e)
            }
        }
    }

    /** Characters that break naive parsers: separators, signs, controls, bidi override, emoji, look-alike letters. */
    const val NASTY = "0123456789abcdefABCDEFxX.,:;/?&=%#@+-_ \t\r\n\u0000\u202e\u200b\"'\\{}[]<>~`!\$^*()|" +
        "\u0430\u0435\u043e\u0440\u0441\u0445\u03b1\u03bf\uff10\uff21\uD83D\uDE00\uD835\uDFCE"

    fun bytes(random: Random, maxLength: Int = 128): ByteArray = random.nextBytes(random.nextInt(maxLength + 1))

    fun text(random: Random, maxLength: Int = 64, alphabet: String = NASTY): String =
        buildString { repeat(random.nextInt(maxLength + 1)) { append(alphabet[random.nextInt(alphabet.length)]) } }

    fun hex(random: Random, maxLength: Int = 64): String = text(random, maxLength, "0123456789abcdefABCDEF")

    fun <T> pick(random: Random, items: List<T>): T = items[random.nextInt(items.size)]

    /** A valid-looking [text] with a few random edits: the inputs real broken or hostile data looks like. */
    fun mutate(random: Random, text: String, alphabet: String = NASTY): String {
        val sb = StringBuilder(text)
        repeat(1 + random.nextInt(4)) {
            when (random.nextInt(5)) {
                0 -> if (sb.isNotEmpty()) sb.deleteCharAt(random.nextInt(sb.length))
                1 -> sb.insert(random.nextInt(sb.length + 1), alphabet[random.nextInt(alphabet.length)])
                2 -> if (sb.isNotEmpty()) sb.setCharAt(random.nextInt(sb.length), alphabet[random.nextInt(alphabet.length)])
                3 -> if (sb.isNotEmpty()) sb.setLength(random.nextInt(sb.length + 1)) // cut off
                else -> if (sb.isNotEmpty()) {
                    val from = random.nextInt(sb.length)
                    sb.insert(random.nextInt(sb.length + 1), sb.substring(from, minOf(sb.length, from + 1 + random.nextInt(8))))
                }
            }
        }
        return sb.toString()
    }

    /** Numbers that sit on the edges: 0, 1, powers of two ±1, uint256 max, then plain random ones. */
    fun uint256(random: Random): BigInteger = when (random.nextInt(6)) {
        0 -> BigInteger.ZERO
        1 -> BigInteger.ONE
        2 -> BigInteger.ONE.shiftLeft(random.nextInt(257)) + BigInteger.valueOf(random.nextLong(-1, 2))
        3 -> BigInteger.ONE.shiftLeft(256) - BigInteger.ONE
        4 -> BigInteger.valueOf(random.nextLong(0, Long.MAX_VALUE))
        else -> BigInteger(random.nextInt(257), java.util.Random(random.nextLong()))
    }.let { if (it.signum() < 0) BigInteger.ZERO else it.min(BigInteger.ONE.shiftLeft(256) - BigInteger.ONE) }

    /** A 32-byte ABI word holding [value]. */
    fun word(value: BigInteger): ByteArray {
        val raw = value.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }
}
