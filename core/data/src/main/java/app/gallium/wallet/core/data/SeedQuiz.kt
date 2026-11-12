package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.HdWalletFactory
import kotlin.random.Random

/**
 * "Did you write it down?" check: asks for [QUESTION_COUNT] random words of the phrase, in phrase
 * order, each with [OPTION_COUNT] choices.
 *
 * The wrong choices come from [decoys] (BIP-39 words that are not in the phrase), never from the phrase itself:
 * otherwise one pass would put up to twelve words of the phrase on screen for anyone looking over a shoulder.
 * The caller passes the words of a throwaway phrase ([decoysFrom]); each decoy is used once per quiz.
 */
class SeedQuiz(words: List<String>, decoys: List<String>, random: Random = Random.Default) {

    /** [position] is 0-based; show it to the user as position + 1. */
    class Question(val position: Int, val answer: String, val options: List<String>) {
        override fun equals(other: Any?): Boolean =
            other is Question && other.position == position && other.answer == answer && other.options == options

        override fun hashCode(): Int = (position * 31 + answer.hashCode()) * 31 + options.hashCode()

        /** No words: a question must never end up in a log or a crash report. */
        override fun toString(): String = "Question(position=$position, options=${options.size})"
    }

    val questions: List<Question>

    init {
        require(words.size >= QUESTION_COUNT) { "Phrase is too short" }
        val inPhrase = words.toSet()
        val pool = ((decoys + FALLBACK_DECOYS).distinct() - inPhrase).shuffled(random)
        val perQuestion = OPTION_COUNT - 1
        check(pool.size >= QUESTION_COUNT * perQuestion) { "Not enough decoy words" }
        val positions = words.indices.shuffled(random).take(QUESTION_COUNT).sorted()
        questions = positions.mapIndexed { index, position ->
            val answer = words[position]
            val wrong = pool.subList(index * perQuestion, (index + 1) * perQuestion)
            Question(position, answer, (wrong + answer).shuffled(random))
        }
    }

    companion object {
        const val QUESTION_COUNT = 3
        const val OPTION_COUNT = 4

        /** Wrong choices for a quiz: the words of two throwaway phrases, made here and dropped right away. */
        fun decoysFrom(factory: HdWalletFactory): List<String> = factory.generate(24).words + factory.generate(24).words

        /** Wordlist words, used only if [decoys] runs short. A phrase can hold at most a few of them. */
        private val FALLBACK_DECOYS = listOf(
            "river", "cannon", "orbit", "maple", "velvet", "harbor", "garden", "pencil", "silver", "rocket",
            "violin", "tunnel", "meadow", "lizard", "jungle", "copper", "basket", "anchor", "planet", "window",
            "ticket", "spider", "museum", "island",
        )
    }
}
