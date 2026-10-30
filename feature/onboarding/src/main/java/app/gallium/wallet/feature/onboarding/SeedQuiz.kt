package app.gallium.wallet.feature.onboarding

import kotlin.random.Random

/**
 * "Did you write it down?" check: asks for [QUESTION_COUNT] random words of the phrase, in phrase
 * order, each with [OPTION_COUNT] choices.
 */
class SeedQuiz(words: List<String>, random: Random = Random.Default) {

    /** [position] is 0-based; show it to the user as position + 1. */
    data class Question(val position: Int, val answer: String, val options: List<String>)

    val questions: List<Question>

    init {
        require(words.size >= QUESTION_COUNT) { "Phrase is too short" }
        val positions = words.indices.shuffled(random).take(QUESTION_COUNT).sorted()
        questions = positions.map { position ->
            val answer = words[position]
            val decoys = (words.distinct() - answer).shuffled(random).take(OPTION_COUNT - 1)
                .let { fromPhrase ->
                    // Phrases with many repeated words (rare) fall back to fixed wordlist words.
                    val extra = (FALLBACK_DECOYS - words.toSet()).take(OPTION_COUNT - 1 - fromPhrase.size)
                    fromPhrase + extra
                }
            Question(position, answer, (decoys + answer).shuffled(random))
        }
    }

    companion object {
        const val QUESTION_COUNT = 3
        const val OPTION_COUNT = 4
        private val FALLBACK_DECOYS = listOf("river", "candle", "orbit", "maple", "velvet", "harbor")
    }
}
