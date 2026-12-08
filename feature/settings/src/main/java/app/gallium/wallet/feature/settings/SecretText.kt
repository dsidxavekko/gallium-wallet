package app.gallium.wallet.feature.settings

/**
 * Spots a recovery phrase or a private key pasted into free text (feedback) before it leaves the phone.
 *
 * A phrase: among any [PHRASE_WORDS] words in a row, at least [MIN_PHRASE_WORDS] are recovery-phrase words. So a
 * phrase with a word or two mistyped, replaced or cut off is still caught: the words that are left give most of it
 * away (two missing words of twelve can be found by trying). Words are the runs of letters, so numbering
 * ("1. legal 2. winner"), commas and line breaks between them don't hide a phrase. Ordinary sentences almost never
 * qualify: short words such as "the", "is" or "a" are not in the BIP-39 list.
 * A private key: 64 hex characters in a row, with or without `0x` (a transaction hash looks the same and is blocked
 * too; better a false alarm than a key on a server).
 */
internal object SecretText {

    /** The shortest recovery phrase. */
    const val PHRASE_WORDS = 12

    /** Phrase words among [PHRASE_WORDS] in a row that are enough to hold the text back. */
    const val MIN_PHRASE_WORDS = 10

    private val WORD = Regex("[A-Za-z]+")
    private val PRIVATE_KEY = Regex("(?<![0-9A-Fa-f])(0[xX])?[0-9A-Fa-f]{64}(?![0-9A-Fa-f])")

    /** True when [text] holds what looks like a recovery phrase or a private key. [isPhraseWord] gets lower-case words. */
    fun looksSecret(text: String, isPhraseWord: (String) -> Boolean): Boolean =
        PRIVATE_KEY.containsMatchIn(text) || hasPhrase(text, isPhraseWord)

    private fun hasPhrase(text: String, isPhraseWord: (String) -> Boolean): Boolean {
        // A sliding window over the last PHRASE_WORDS words: whether each was a phrase word, and how many were.
        val window = ArrayDeque<Boolean>(PHRASE_WORDS)
        var phraseWords = 0
        for (match in WORD.findAll(text)) {
            val hit = isPhraseWord(match.value.lowercase())
            window.addLast(hit)
            if (hit) phraseWords++
            if (window.size > PHRASE_WORDS && window.removeFirst()) phraseWords--
            if (phraseWords >= MIN_PHRASE_WORDS) return true
        }
        return false
    }
}
