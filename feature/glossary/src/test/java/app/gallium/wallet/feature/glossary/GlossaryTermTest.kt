package app.gallium.wallet.feature.glossary

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GlossaryTermTest {

    @Test
    fun idsAreUniqueAndSafeInARoute() {
        val ids = GlossaryTerm.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // An id goes into a navigation route, so it can't hold characters that route syntax uses.
        ids.forEach { assertTrue(it, it.matches(Regex("[a-z0-9-]+"))) }
    }

    @Test
    fun everyTermHasATitleAndAMeaning() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        GlossaryTerm.entries.forEach { term ->
            assertTrue("${term.id} title", context.getString(term.title).isNotBlank())
            assertTrue("${term.id} meaning", context.getString(term.meaning).isNotBlank())
        }
    }

    @Test
    fun byIdFindsATermAndIgnoresAnythingElse() {
        GlossaryTerm.entries.forEach { assertEquals(it, GlossaryTerm.byId(it.id)) }
        assertNull(GlossaryTerm.byId(null))
        assertNull(GlossaryTerm.byId(""))
        assertNull(GlossaryTerm.byId("no-such-term"))
    }
}
