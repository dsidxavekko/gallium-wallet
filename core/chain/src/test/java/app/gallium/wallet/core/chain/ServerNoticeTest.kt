package app.gallium.wallet.core.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerNoticeTest {
    @Test
    fun `version and message are read and cleaned`() {
        val notice = ServerNoticeApi.parse("""{"latestVersion":"0.9.2","message":{"text":"Payments are slow right now.","level":"warning"}}""")
        assertEquals("0.9.2", notice.latestVersion)
        assertEquals(PublisherMessage("Payments are slow right now.", warning = true), notice.message)
        assertEquals(ServerNotice(null, null), ServerNoticeApi.parse("""{"latestVersion":null,"message":null}"""))
    }

    @Test
    fun `odd versions and messages with links are dropped`() {
        val notice = ServerNoticeApi.parse("""{"latestVersion":"1.0-beta","message":{"text":"Get it at evil.xyz","level":"info"}}""")
        assertNull(notice.latestVersion)
        assertNull(notice.message)
        assertFalse(ServerNoticeApi.parse("""{"message":{"text":"Hi","level":"strange"}}""").message!!.warning)
        assertThrows(ChainException::class.java) { ServerNoticeApi.parse("[]") }
        assertThrows(ChainException::class.java) { ServerNoticeApi.parse("<html>") }
    }

    @Test
    fun `versions compare number by number`() {
        assertTrue(AppVersion.isNewer("0.9.2", "0.9.1"))
        assertTrue(AppVersion.isNewer("0.10.0", "0.9.9"))
        assertTrue(AppVersion.isNewer("1.0", "0.9.1-debug"))
        assertFalse(AppVersion.isNewer("0.9.1", "0.9.1"))
        assertFalse(AppVersion.isNewer("0.9.1", "0.9.1-debug"))
        assertFalse(AppVersion.isNewer("0.9.0", "0.9.1"))
        assertFalse(AppVersion.isNewer("junk", "0.9.1"))
        assertFalse(AppVersion.isNewer("0.9.2", "junk"))
    }

    @Test
    fun `explanations are cleaned and empty ones are errors`() {
        assertEquals("This sent 5 EURC.", ServerCallExplainApi.parse("""{"summary":"This sent 5 EURC."}"""))
        assertThrows(ChainException::class.java) { ServerCallExplainApi.parse("""{"summary":"Claim at evil.xyz"}""") }
        assertThrows(ChainException::class.java) { ServerCallExplainApi.parse("""{"error":"x"}""") }
    }
}
