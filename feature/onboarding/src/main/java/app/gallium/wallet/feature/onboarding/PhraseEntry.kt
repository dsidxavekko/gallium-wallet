package app.gallium.wallet.feature.onboarding

/**
 * Word-by-word seed phrase input driven by the in-app keyboard. Immutable: every action returns a new entry.
 *
 * [current] is the slot being typed into.
 */
data class PhraseEntry(val words: List<String>, val current: Int) {

    val isComplete: Boolean get() = words.all { it.isNotEmpty() }

    val currentWord: String get() = words[current]

    /** Appends a letter to the current slot. Only a–z; BIP-39 words are at most 8 letters. */
    fun type(letter: Char): PhraseEntry {
        val c = letter.lowercaseChar()
        if (c !in 'a'..'z' || currentWord.length >= MAX_WORD_LENGTH) return this
        return copy(words = words.replace(current, currentWord + c))
    }

    /** Deletes a letter; on an empty slot moves back to the previous one. */
    fun backspace(): PhraseEntry = when {
        currentWord.isNotEmpty() -> copy(words = words.replace(current, currentWord.dropLast(1)))
        current > 0 -> copy(current = current - 1)
        else -> this
    }

    /** Puts [word] into the current slot and moves to the next slot. */
    fun fill(word: String): PhraseEntry = copy(words = words.replace(current, word)).next()

    /** Moves to the next slot (stays on the last one). */
    fun next(): PhraseEntry = copy(current = (current + 1).coerceAtMost(words.lastIndex))

    fun select(index: Int): PhraseEntry = if (index in words.indices) copy(current = index) else this

    /** Switches between 12 and 24 words, keeping what was typed. */
    fun withCount(count: Int): PhraseEntry {
        require(count in WORD_COUNTS)
        val resized = words.take(count) + List((count - words.size).coerceAtLeast(0)) { "" }
        return PhraseEntry(resized, current.coerceAtMost(count - 1))
    }

    /**
     * Fills slots from pasted text. A single word goes into the current slot. A full 12- or 24-word paste also switches the word count.
     * Anything that is not a–z is dropped from each word, so it shows up as an invalid word to fix.
     */
    fun paste(text: String, isValidPhrase: (List<String>) -> Boolean = { false }): PhraseEntry {
        // Only the start of a huge clipboard is looked at: every window of words below is a checksum check.
        val all = text.take(MAX_PASTE_CHARS).lowercase().split(Regex("\\s+"))
            .map { word -> word.filter { it in 'a'..'z' }.take(MAX_WORD_LENGTH) }
            .filter { it.isNotEmpty() }
            .take(MAX_PASTE_WORDS)
        if (all.isEmpty()) return this
        // One word is a correction of one slot, not a phrase: the words already typed stay.
        if (all.size == 1) return fill(all.single())
        // A phrase inside other text ("my seed: …", a note around it): the one run of 24 or 12 words that is a real
        // phrase (its checksum fits) is taken, rather than the first words, which would shift every slot.
        val pasted = if (all.size in WORD_COUNTS) all else embeddedPhrase(all, isValidPhrase) ?: all
        val count = if (pasted.size in WORD_COUNTS) pasted.size else words.size
        val filled = List(count) { i -> pasted.getOrElse(i) { "" } }
        val firstEmpty = filled.indexOfFirst { it.isEmpty() }
        return PhraseEntry(filled, if (firstEmpty == -1) count - 1 else firstEmpty)
    }

    private fun embeddedPhrase(words: List<String>, isValidPhrase: (List<String>) -> Boolean): List<String>? {
        for (size in WORD_COUNTS.sortedDescending()) {
            val found = (0..words.size - size).map { words.subList(it, it + size) }.filter(isValidPhrase)
            // Exactly one fits: with several, the choice is the person's to make by typing.
            if (found.size == 1) return found.single()
        }
        return null
    }

    /** Slots holding a finished word that is not in the wordlist. The slot being typed is skipped. */
    fun invalidPositions(isValidWord: (String) -> Boolean): Set<Int> =
        words.indices.filter { i -> i != current && words[i].isNotEmpty() && !isValidWord(words[i]) }.toSet()

    override fun toString(): String = "PhraseEntry(${words.size} words, ***)"

    companion object {
        val WORD_COUNTS = setOf(12, 24)
        const val MAX_WORD_LENGTH = 8

        /** A phrase inside pasted text is looked for only in the first words: at most ~2 × 100 checksum checks. */
        const val MAX_PASTE_WORDS = 100
        const val MAX_PASTE_CHARS = 4_000

        fun empty(count: Int = 12) = PhraseEntry(List(count) { "" }, 0)

        private fun List<String>.replace(index: Int, value: String) =
            toMutableList().also { it[index] = value }
    }
}
