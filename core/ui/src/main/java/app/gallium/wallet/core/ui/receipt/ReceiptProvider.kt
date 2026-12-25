package app.gallium.wallet.core.ui.receipt

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.util.UUID

/**
 * Hands the last shared receipt to the app the person picked. The picture is kept in memory only: a file would stay on
 * the phone and show, to someone looking through it, a payment of a wallet that is not open. Not exported: an app can
 * read exactly the one address it was given, and only because the share sheet granted it.
 */
class ReceiptProvider : ContentProvider() {

    override fun onCreate() = true

    override fun getType(uri: Uri): String? = if (find(uri) != null) MIME else null

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? {
        val picture = find(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns, 1).apply {
            addRow(
                columns.map {
                    when (it) {
                        OpenableColumns.DISPLAY_NAME -> FILE_NAME
                        OpenableColumns.SIZE -> picture.size
                        else -> null
                    }
                },
            )
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val picture = find(uri).takeIf { mode == "r" } ?: throw FileNotFoundException()
        val thread = HandlerThread("receipt").apply { start() }
        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize() = picture.size.toLong()

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                if (offset >= picture.size) return 0
                val count = minOf(size, picture.size - offset.toInt())
                picture.copyInto(data, 0, offset.toInt(), offset.toInt() + count)
                return count
            }

            override fun onRelease() {
                thread.quitSafely()
            }
        }
        return try {
            requireNotNull(context).getSystemService(StorageManager::class.java)
                .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper))
        } catch (e: Exception) {
            thread.quitSafely()
            throw FileNotFoundException().apply { initCause(e) }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val MIME = "image/png"
        private const val FILE_NAME = "receipt.png"

        @Volatile private var held: Pair<String, ByteArray>? = null

        private fun find(uri: Uri): ByteArray? = held?.takeIf { it.first == uri.lastPathSegment }?.second

        /** Keeps [png] until the next receipt (or the end of the process) and returns its one-time address. */
        fun hold(context: Context, png: ByteArray): Uri {
            val id = UUID.randomUUID().toString()
            held = id to png
            return Uri.Builder().scheme("content").authority("${context.packageName}.receipt").appendPath(id).build()
        }
    }
}
