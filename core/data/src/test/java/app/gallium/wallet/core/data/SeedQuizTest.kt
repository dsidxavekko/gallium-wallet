package app.gallium.wallet.core.data

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeedQuizTest {

    private val words = listOf(
        "legal", "winner", "thank", "year", "wave", "sausage",
        "worth", "useful", "legal", "winner", "thank", "yellow",
    )

    /** Words of another phrase; two of them ("legal", "thank") are also in [words] and must never be offered. */
    private val decoys = listOf(
        "ocean", "pilot", "frost", "ladder", "bamboo", "legal", "nephew", "quantum", "salmon", "thank", "turtle",
        "uncle", "wagon", "zebra",
    )

    @Test
    fun `no wrong choice is a word of the phrase`() {
        repeat(200) { seed ->
            val quiz = SeedQuiz(words, decoys, Random(seed))
            val wrong = quiz.questions.flatMap { q -> q.options - q.answer }
            assertTrue(wrong.none { it in words })
            // Each wrong word is used once: one that turns up in every question would give itself away.
            assertEquals(wrong.size, wrong.toSet().size)
        }
    }

    @Test
    fun `falls back to built-in wordlist words when the decoys run short`() {
        repeat(50) { seed ->
            SeedQuiz(words, emptyList(), Random(seed)).questions.forEach { q ->
                assertEquals(4, q.options.toSet().size)
                assertTrue((q.options - q.answer).none { it in words })
            }
        }
    }

    @Test
    fun `a question prints no words`() {
        val text = SeedQuiz(words, decoys, Random(1)).questions.joinToString()
        assertTrue(words.none { it in text } && decoys.none { it in text })
    }

    @Test
    fun `asks three distinct positions in phrase order`() {
        repeat(200) { seed ->
            val positions = SeedQuiz(words, decoys, Random(seed)).questions.map { it.position }
            assertEquals(3, positions.size)
            assertEquals(positions.sorted(), positions)
            assertEquals(3, positions.toSet().size)
        }
    }

    @Test
    fun `each question has four distinct options including the answer`() {
        repeat(200) { seed ->
            SeedQuiz(words, decoys, Random(seed)).questions.forEach { q ->
                assertEquals(words[q.position], q.answer)
                assertEquals(4, q.options.size)
                assertEquals(4, q.options.toSet().size)
                assertTrue(q.answer in q.options)
            }
        }
    }

    @Test
    fun `works when the phrase repeats one word`() {
        val repeated = List(11) { "abandon" } + "about"
        repeat(50) { seed ->
            SeedQuiz(repeated, decoys, Random(seed)).questions.forEach { q ->
                assertEquals(4, q.options.toSet().size)
                assertTrue(q.answer in q.options)
            }
        }
    }
}
