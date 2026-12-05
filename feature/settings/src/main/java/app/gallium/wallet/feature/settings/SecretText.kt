package app.gallium.wallet.feature.settings

/**
 * Spots a recovery phrase or a private key pasted into free text (feedback) before it leaves the phone.
 *
 * A phrase: [PHRASE_WORDS] or more words in a row that are all recovery-phrase words. Words are the runs of letters,
 * so numbering ("1. legal 2. winner"), commas and line breaks between them don't hide a phrase. Ordinary sentences
 * almost never qualify: short words such as "the", "is" or "a" are not in the BIP-39 list.
 * A private key: 64 hex characters in a row, with or without `0x` (a transaction hash looks the same and is blocked
 * too; better a false alarm than a key on a server).
 */
internal object SecretText {

    /** The shortest recovery phrase. */
    const val PHRASE_WORDS = 12

    private val WORD = Regex("[A-Za-z]+")
    private val PRIVATE_KEY = Regex("(?<![0-9A-Fa-f])(0[xX])?[0-9A-Fa-f]{64}(?![0-9A-Fa-f])")

    /** True when [text] holds what looks like a recovery phrase or a private key. [isPhraseWord] gets lower-case words. */
    fun looksSecret(text: String, isPhraseWord: (String) -> Boolean): Boolean =
        PRIVATE_KEY.containsMatchIn(text) || hasPhrase(text, isPhraseWord)

    private fun hasPhrase(text: String, isPhraseWord: (String) -> Boolean): Boolean {
        var run = 0
        for (match in WORD.findAll(text)) {
            run = if (isPhraseWord(match.value.lowercase())) run + 1 else 0
            if (run >= PHRASE_WORDS) return true
        }
        return false
    }
}
