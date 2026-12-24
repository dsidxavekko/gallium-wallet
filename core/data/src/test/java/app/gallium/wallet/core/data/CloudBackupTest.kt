package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.SeedPhrase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CloudBackupTest {
    private val phrase = SeedPhrase.parse(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
    )!!
    private val password = "correct horse battery staple"

    /** A cloud that keeps one file in memory. */
    private class MemoryStore : CloudBackupStore {
        var file: ByteArray? = null
        var failure: CloudBackupException? = null
        var tokens = mutableListOf<String>()

        override suspend fun put(accessToken: String, file: ByteArray) {
            failure?.let { throw it }
            tokens += accessToken
            this.file = file
        }

        override suspend fun get(accessToken: String): ByteArray? {
            failure?.let { throw it }
            return file
        }
    }

    private val store = MemoryStore()
    private val backup = CloudBackup(store, Dispatchers.Unconfined, iterations = 1000)

    @Test
    fun savedBackupComesBackWithThePassword() = runTest {
        assertEquals(BackupResult.Saved, backup.backUp(phrase, password.toCharArray(), "tok"))
        val result = backup.restore(password.toCharArray(), "tok") as RestoreResult.Found
        assertEquals(phrase, result.phrase)
    }

    @Test
    fun theFileInTheCloudDoesNotContainThePhrase() = runTest {
        backup.backUp(phrase, password.toCharArray(), "tok")
        assertTrue(!String(store.file!!, Charsets.ISO_8859_1).contains("abandon"))
    }

    @Test
    fun wrongPasswordIsTold() = runTest {
        backup.backUp(phrase, password.toCharArray(), "tok")
        assertEquals(RestoreResult.WrongPassword, backup.restore("another long password".toCharArray(), "tok"))
    }

    @Test
    fun noBackupYet() = runTest {
        assertEquals(RestoreResult.NoBackup, backup.restore(password.toCharArray(), "tok"))
    }

    @Test
    fun damagedFileIsReportedNotCrashed() = runTest {
        store.file = ByteArray(40) { it.toByte() }
        assertEquals(RestoreResult.Damaged, backup.restore(password.toCharArray(), "tok"))
    }

    @Test
    fun shortPasswordIsRefusedAndNothingIsUploaded() = runTest {
        assertEquals(BackupResult.Failed, backup.backUp(phrase, "short".toCharArray(), "tok"))
        assertNull(store.file)
    }

    @Test
    fun passwordsAreWipedAfterUse() = runTest {
        val a = password.toCharArray()
        backup.backUp(phrase, a, "tok")
        assertTrue(a.all { it == '0' })
        val b = password.toCharArray()
        backup.restore(b, "tok")
        assertTrue(b.all { it == '0' })
    }

    @Test
    fun refusedTokenMeansAskGoogleAgain() = runTest {
        store.failure = CloudBackupException("no", unauthorized = true)
        assertEquals(BackupResult.NeedsGoogle, backup.backUp(phrase, password.toCharArray(), "tok"))
        assertEquals(RestoreResult.NeedsGoogle, backup.restore(password.toCharArray(), "tok"))
    }

    @Test
    fun networkFailureIsAFailure() = runTest {
        store.failure = CloudBackupException("offline")
        assertEquals(BackupResult.Failed, backup.backUp(phrase, password.toCharArray(), "tok"))
        assertEquals(RestoreResult.Failed, backup.restore(password.toCharArray(), "tok"))
    }

    @Test
    fun aBackupThatReadsBackDifferentlyIsNotCalledSaved() = runTest {
        val lying = object : CloudBackupStore {
            var written = false
            override suspend fun put(accessToken: String, file: ByteArray) {
                written = true
            }
            override suspend fun get(accessToken: String): ByteArray? = if (written) ByteArray(10) else null
        }
        assertEquals(BackupResult.Failed, CloudBackup(lying, Dispatchers.Unconfined, 1000).backUp(phrase, password.toCharArray(), "t"))
    }

    private val otherPhrase = SeedPhrase.parse("legal winner thank year wave sausage worth useful legal winner thank yellow")!!

    @Test
    fun anotherWalletsBackupIsNotOverwrittenUnasked() = runTest {
        backup.backUp(otherPhrase, password.toCharArray(), "tok")
        val theirs = store.file

        assertEquals(BackupResult.OtherBackup, backup.backUp(phrase, password.toCharArray(), "tok"))
        assertTrue(store.file === theirs)

        assertEquals(BackupResult.Saved, backup.backUp(phrase, password.toCharArray(), "tok", replace = true))
        assertTrue(store.file !== theirs)
    }

    @Test
    fun aBackupUnderAnotherPasswordIsNotOverwrittenUnasked() = runTest {
        backup.backUp(phrase, "another long password".toCharArray(), "tok")
        val old = store.file
        assertEquals(BackupResult.OtherBackup, backup.backUp(phrase, password.toCharArray(), "tok"))
        assertTrue(store.file === old)
    }

    @Test
    fun aFileThatCannotBeReadCountsAsAnotherBackup() = runTest {
        val unknown = byteArrayOf('G'.code.toByte(), 'W'.code.toByte(), 'B'.code.toByte(), 2, 1, 0, 0, 0)
        store.file = unknown
        assertEquals(BackupResult.OtherBackup, backup.backUp(phrase, password.toCharArray(), "tok"))
        assertTrue(store.file === unknown)
    }

    @Test
    fun anOversizedFileCountsAsAnotherBackup() = runTest {
        var writes = 0
        val big = object : CloudBackupStore {
            override suspend fun put(accessToken: String, file: ByteArray) {
                writes++
            }
            override suspend fun get(accessToken: String): ByteArray = throw CloudBackupException("big", oversized = true)
        }
        val result = CloudBackup(big, Dispatchers.Unconfined, 1000).backUp(phrase, password.toCharArray(), "tok")
        assertEquals(BackupResult.OtherBackup, result)
        assertEquals(0, writes)
    }

    @Test
    fun theSameWalletAndPasswordSaveOverTheirOwnBackup() = runTest {
        backup.backUp(phrase, password.toCharArray(), "tok")
        assertEquals(BackupResult.Saved, backup.backUp(phrase, password.toCharArray(), "tok"))
    }
}

class DriveBackupStoreTest {
    private val server = MockWebServer()
    private lateinit var store: DriveBackupStore

    @Before
    fun start() {
        server.start()
        store = DriveBackupStore(OkHttpClient(), Dispatchers.Unconfined, server.url("/").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.close()

    private fun reply(body: String = "", code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun firstUploadCreatesTheFileInTheHiddenFolder() = runTest {
        reply("""{"files":[]}""")
        reply("""{"id":"abc"}""")
        store.put("tok", byteArrayOf(1, 2, 3))

        val list = server.takeRequest()
        assertEquals("appDataFolder", list.url.queryParameter("spaces"))
        assertEquals("Bearer tok", list.headers["Authorization"])
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertTrue(create.url.toString().contains("uploadType=multipart"))
        val body = create.body!!.utf8()
        assertTrue(body.contains(""""parents":["appDataFolder"]"""))
    }

    @Test
    fun laterUploadsReplaceTheSameFile() = runTest {
        reply("""{"files":[{"id":"file_1-A"}]}""")
        reply("""{"id":"file_1-A"}""")
        store.put("tok", byteArrayOf(9))
        server.takeRequest()
        val update = server.takeRequest()
        assertEquals("PATCH", update.method)
        assertEquals("/upload/drive/v3/files/file_1-A", update.url.encodedPath)
        assertArrayEquals(byteArrayOf(9), update.body!!.toByteArray())
    }

    @Test
    fun theNewestFileIsAskedFor() = runTest {
        reply("""{"files":[{"id":"f1"}]}""")
        reply("hello")
        store.get("tok")
        assertEquals("modifiedTime desc", server.takeRequest().url.queryParameter("orderBy"))
    }

    @Test
    fun aFileDeletedSinceTheListingIsCreatedAgain() = runTest {
        reply("""{"files":[{"id":"gone"}]}""")
        reply(code = 404)
        reply("""{"id":"new"}""")
        store.put("tok", byteArrayOf(7))
        server.takeRequest()
        assertEquals("PATCH", server.takeRequest().method)
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertTrue(create.url.toString().contains("uploadType=multipart"))
    }

    @Test
    fun otherUploadErrorsAreNotRetriedAsANewFile() = runTest {
        reply("""{"files":[{"id":"f1"}]}""")
        reply(code = 500)
        assertThrows(CloudBackupException::class.java) { kotlinx.coroutines.runBlocking { store.put("tok", byteArrayOf(7)) } }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun downloadReturnsTheBytes() = runTest {
        reply("""{"files":[{"id":"f1"}]}""")
        reply("hello")
        assertEquals("hello", String(store.get("tok")!!))
    }

    @Test
    fun noFileMeansNull() = runTest {
        reply("""{"files":[]}""")
        assertNull(store.get("tok"))
    }

    @Test
    fun unauthorizedIsMarked() = runTest {
        reply(code = 401)
        val e = runCatching { store.get("tok") }.exceptionOrNull() as CloudBackupException
        assertTrue(e.unauthorized)
    }

    @Test
    fun serverErrorIsNotUnauthorized() = runTest {
        reply(code = 500)
        val e = runCatching { store.get("tok") }.exceptionOrNull() as CloudBackupException
        assertTrue(!e.unauthorized)
    }

    @Test
    fun aHostileFileIdIsNotPutIntoAUrl() = runTest {
        reply("""{"files":[{"id":"../../evil?x=1"}]}""")
        assertThrows(CloudBackupException::class.java) { kotlinx.coroutines.runBlocking { store.get("tok") } }
    }

    @Test
    fun anOversizedReplyIsRejected() = runTest {
        reply("""{"files":[{"id":"f1"}]}""")
        reply("x".repeat(100_000))
        val e = assertThrows(CloudBackupException::class.java) { kotlinx.coroutines.runBlocking { store.get("tok") } }
        assertTrue(e.oversized)
    }

    @Test
    fun tokenNeverAppearsInErrors() = runTest {
        reply(code = 500)
        val e = runCatching { store.get("secret-token") }.exceptionOrNull()!!
        assertTrue(!e.message!!.contains("secret-token"))
    }
}
