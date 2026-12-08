package app.gallium.wallet.core.chain

import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GalliumServerTest {

    // --- the build-time address ---

    @Test
    fun aCleanHttpsAddressIsKeptWithoutTheTrailingSlash() {
        assertEquals("https://108.61.179.88", ServerAddress.normalise("https://108.61.179.88/", cleartextAllowed = false))
        assertEquals("https://example.org/gallium", ServerAddress.normalise(" https://example.org/gallium/ ", cleartextAllowed = false))
    }

    @Test
    fun anAddressWithoutASchemeMeansNoServerInsteadOfACrash() {
        assertNull(ServerAddress.normalise("108.61.179.88", cleartextAllowed = true))
        assertNull(ServerAddress.normalise("not a url", cleartextAllowed = true))
        assertNull(ServerAddress.normalise("", cleartextAllowed = true))
        assertNull(ServerAddress.normalise("   ", cleartextAllowed = true))
    }

    @Test
    fun cleartextIsOnlyAcceptedWhereTheBuildAllowsIt() {
        val emulator = "http" + "://10.0.2.2:8080"
        assertNull(ServerAddress.normalise(emulator, cleartextAllowed = false))
        assertEquals(emulator, ServerAddress.normalise(emulator, cleartextAllowed = true))
    }

    @Test
    fun anAddressWithAQueryOrCredentialsIsRefused() {
        assertNull(ServerAddress.normalise("https://example.org/?x=1", cleartextAllowed = false))
        assertNull(ServerAddress.normalise("https://example.org/#top", cleartextAllowed = false))
        assertNull(ServerAddress.normalise("https://user:pw@example.org", cleartextAllowed = false))
    }

    @Test
    fun theConfiguredAddressIsAlwaysUsable() {
        // Whatever this build was given, it is either empty or a valid base URL.
        val base = GalliumServer.baseUrl
        assertTrue(base.isEmpty() || ServerAddress.normalise(base, cleartextAllowed = true) == base)
    }

    // --- certificate pins ---

    @Test
    fun everyPinIsTheKeyOfAPublishedLetsEncryptRoot() {
        val roots = listOf("isrgrootx1.pem", "isrg-root-x2.pem", "root-ye.pem", "root-yr.pem").map(::certificate)
        assertEquals(roots.map { CertificatePinner.pin(it) }, ServerPins.LETS_ENCRYPT_ROOTS)
    }

    @Test
    fun onlyTheServerItselfIsPinned() {
        val pinner = ServerPins.pinner("https://108.61.179.88")
        assertEquals(ServerPins.LETS_ENCRYPT_ROOTS.size, pinner.pins.size)
        assertTrue(pinner.pins.all { it.pattern == "108.61.179.88" })
        assertTrue(pinner.findMatchingPins("rpc.mainnet.arc.io").isEmpty())
    }

    @Test
    fun noServerOrAnUnencryptedOneHasNothingToPin() {
        assertEquals(CertificatePinner.DEFAULT, ServerPins.pinner(""))
        assertEquals(CertificatePinner.DEFAULT, ServerPins.pinner("http" + "://10.0.2.2:8080"))
    }

    private fun certificate(name: String): X509Certificate =
        checkNotNull(javaClass.getResourceAsStream("/letsencrypt/$name")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }

    // --- redirects ---

    @Test
    fun aRedirectedRpcCallFailsPlainlyInsteadOfBecomingAGet() {
        MockWebServer().use { node ->
            node.start()
            node.enqueue(MockResponse.Builder().code(301).addHeader("Location", node.url("/elsewhere")).build())
            node.enqueue(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":"0x1"}""").build())
            val rpc = JsonRpcClient(OkHttpClient().withoutRedirects(), listOf(node.url("/").toString()), expectedChainId = null)
            assertThrows(ChainException::class.java) {
                runBlocking { rpc.call("eth_blockNumber", JsonArray(emptyList())) }
            }
            // The redirect was not followed.
            assertEquals(1, node.requestCount)
        }
    }
}
