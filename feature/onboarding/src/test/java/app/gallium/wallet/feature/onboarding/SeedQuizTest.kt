package app.gallium.wallet.feature.onboarding

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeedQuizTest {

    private val words = listOf(
        "legal", "winner", "thank", "year", "wave", "sausage",
        "worth", "useful", "legal", "winner", "thank", "yellow",
    )

    @Test
    fun `asks three distinct positions in phrase order`() {
        repeat(200) { seed ->
            val positions = SeedQuiz(words, Random(seed)).questions.map { it.position }
            assertEquals(3, positions.size)
            assertEquals(positions.sorted(), positions)
            assertEquals(3, positions.toSet().size)
        }
    }

    @Test
    fun `each question has four distinct options including the answer`() {
        repeat(200) { seed ->
            SeedQuiz(words, Random(seed)).questions.forEach { q ->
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
            SeedQuiz(repeated, Random(seed)).questions.forEach { q ->
                assertEquals(4, q.options.toSet().size)
                assertTrue(q.answer in q.options)
            }
        }
    }
}
