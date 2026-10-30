package app.gallium.wallet.core.crypto

/**
 * A BIP-39 mnemonic as a list of normalized words.
 *
 * This only checks the shape (word count, lowercase latin words). Checksum and wordlist validation
 * is done by [HdWalletFactory.isValid].
 *
 * [toString] is masked on purpose so the phrase can never end up in logs or crash reports.
 */
class SeedPhrase private constructor(val words: List<String>) {

    /** Space-separated phrase. Only call this when handing the phrase to the crypto library or storage. */
    fun reveal(): String = words.joinToString(" ")

    override fun toString(): String = "SeedPhrase(${words.size} words, ***)"

    override fun equals(other: Any?): Boolean = other is SeedPhrase && other.words == words

    override fun hashCode(): Int = words.hashCode()

    companion object {
        val ALLOWED_WORD_COUNTS = setOf(12, 24)

        private val WORD = Regex("^[a-z]+$")

        /** Normalizes whitespace and case. Returns null if the text is not 12 or 24 latin words. */
        fun parse(text: String): SeedPhrase? {
            val words = text.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size !in ALLOWED_WORD_COUNTS) return null
            if (!words.all { WORD.matches(it) }) return null
            return SeedPhrase(words)
        }
    }
}
