package app.gallium.wallet.core.data

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The cloud failed or refused. The message never contains the access token. */
class CloudBackupException(
    message: String,
    val unauthorized: Boolean = false,
    val code: Int? = null,
    /** The file there is larger than any backup this version writes. */
    val oversized: Boolean = false,
) : Exception(message)

/** Where the encrypted backup file lives. It holds one file per Google account. */
interface CloudBackupStore {
    /** Creates or replaces the backup file. */
    suspend fun put(accessToken: String, file: ByteArray)

    /** The backup file, or null when this account has none yet. */
    suspend fun get(accessToken: String): ByteArray?
}

/**
 * Google Drive "app data" folder over plain REST. The folder is hidden from the person's own files and only this
 * app (signed with a key registered for our OAuth client) can read it; the scope is `drive.appdata`.
 * Only the encrypted file ever goes there.
 */
class DriveBackupStore(
    private val http: OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val base: String = "https://www.googleapis.com",
) : CloudBackupStore {

    override suspend fun put(accessToken: String, file: ByteArray) = withContext(io) {
        val id = findId(accessToken)
        if (id != null) {
            val replace = Request.Builder().url("$base/upload/drive/v3/files/$id?uploadType=media".toHttpUrl())
                .patch(file.toRequestBody(OCTET))
                .header("Authorization", "Bearer $accessToken").build()
            try {
                call(replace) { }
                return@withContext
            } catch (e: CloudBackupException) {
                // The file went away between the listing and the upload (deleted elsewhere): make a new one.
                if (e.code != 404) throw e
            }
        }
        val metadata = """{"name":"$FILE_NAME","parents":["appDataFolder"]}""".toRequestBody(JSON)
        val body = MultipartBody.Builder().setType(RELATED)
            .addPart(metadata)
            .addPart(file.toRequestBody(OCTET))
            .build()
        val create = Request.Builder().url("$base/upload/drive/v3/files?uploadType=multipart".toHttpUrl()).post(body)
            .header("Authorization", "Bearer $accessToken").build()
        call(create) { }
    }

    override suspend fun get(accessToken: String): ByteArray? = withContext(io) {
        val id = findId(accessToken) ?: return@withContext null
        val request = Request.Builder().url("$base/drive/v3/files/$id?alt=media".toHttpUrl())
            .header("Authorization", "Bearer $accessToken").build()
        call(request) { it }
    }

    /**
     * The backup file's id. Should there ever be two files with its name (a create whose listing came back empty),
     * the newest one is used for both saving and restoring, so a restore never reads an older backup than the last save.
     */
    private fun findId(accessToken: String): String? {
        val url = "$base/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name = '$FILE_NAME' and trashed = false")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("pageSize", "1")
            .build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
        val text = call(request) { String(it, Charsets.UTF_8) }
        val id = ID.find(text)?.groupValues?.get(1) ?: return null
        // The id goes into a URL path: accept only what Drive ids look like.
        if (!SAFE_ID.matches(id)) throw CloudBackupException("Unexpected reply from Drive")
        return id
    }

    private fun <T> call(request: Request, read: (ByteArray) -> T): T {
        try {
            http.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) throw CloudBackupException("Drive refused access", unauthorized = true)
                if (!response.isSuccessful) throw CloudBackupException("Drive error ${response.code}", code = response.code)
                val source = response.body.source()
                source.request(MAX_BYTES + 1)
                if (source.buffer.size > MAX_BYTES) throw CloudBackupException("Unexpected reply from Drive", oversized = true)
                return read(source.readByteArray())
            }
        } catch (e: IOException) {
            throw CloudBackupException("No connection to Drive")
        }
    }

    private companion object {
        const val FILE_NAME = "gallium-backup.gwb"
        const val MAX_BYTES = 16_384L
        val OCTET = "application/octet-stream".toMediaType()
        val JSON = "application/json; charset=UTF-8".toMediaType()
        val RELATED = "multipart/related".toMediaType()
        val ID = Regex(""""id"\s*:\s*"([^"]+)"""")
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
