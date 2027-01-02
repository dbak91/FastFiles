package uk.co.dbak91.fastfiles

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Lightweight zero-dependency FileProvider exposing files under external storage
 * via scoped content:// URIs for ACTION_VIEW and ACTION_SEND intents.
 */
class LocalFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val file = resolveFile(uri)
        return mimeTypeFor(file.name)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveFile(uri)
        if (!file.exists() || !file.isFile) throw FileNotFoundException(file.absolutePath)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun resolveFile(uri: Uri): File {
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val rel = uri.encodedPath?.removePrefix("/ext/")?.let { Uri.decode(it) }
            ?: throw FileNotFoundException("Invalid URI: $uri")
        val target = File(root, rel).canonicalFile
        val rootPrefix = root.path.trimEnd(File.separatorChar) + File.separatorChar
        if (target.path != root.path && !target.path.startsWith(rootPrefix)) {
            throw SecurityException("Path escapes external storage root")
        }
        return target
    }

    companion object {
        const val AUTHORITY = "uk.co.dbak91.fastfiles.fileprovider"

        fun uriFor(file: File): Uri {
            val root = Environment.getExternalStorageDirectory().canonicalFile
            val canon = file.canonicalFile
            val rel = canon.relativeTo(root).path.replace(File.separatorChar, '/')
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("ext")
                .appendEncodedPath(rel.split('/').joinToString("/") { Uri.encode(it) })
                .build()
        }

        fun mimeTypeFor(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext == "apk") return "application/vnd.android.package-archive"
            if (ext.isNotEmpty()) {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
            }
            return "*/*"
        }
    }
}
