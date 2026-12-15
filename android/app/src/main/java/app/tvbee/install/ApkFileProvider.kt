package app.tvbee.install

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Minimal zero-dependency read-only FileProvider exposing staged APK files in externalCacheDir
 * to the system package installer on Android 7.0+ (API 24+) when falling back to ACTION_VIEW.
 */
class ApkFileProvider : ContentProvider() {
    companion object {
        private val SAFE_NAME = Regex("^install-[A-Za-z0-9._-]+\\.apk$")

        fun authority(ctx: Context): String = "${ctx.packageName}.apkprovider"

        fun uriFor(ctx: Context, file: File): Uri =
            Uri.Builder().scheme("content").authority(authority(ctx)).appendPath(file.name).build()
    }

    override fun onCreate(): Boolean = true

    private fun resolveFile(uri: Uri): File {
        val name = uri.lastPathSegment?.takeIf { SAFE_NAME.matches(it) }
            ?: throw FileNotFoundException("Invalid apk uri")
        val ctx = context ?: throw FileNotFoundException("No context")
        val dir = ctx.externalCacheDir ?: throw FileNotFoundException("No external cache dir")
        val file = File(dir, name)
        if (!file.canonicalPath.startsWith(dir.canonicalPath + File.separator) || !file.isFile) {
            throw FileNotFoundException("APK not found")
        }
        return file
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val outCols = ArrayList<String>(cols.size)
        val values = ArrayList<Any>(cols.size)
        for (c in cols) {
            when (c) {
                OpenableColumns.DISPLAY_NAME -> { outCols += c; values += file.name }
                OpenableColumns.SIZE -> { outCols += c; values += file.length() }
            }
        }
        return MatrixCursor(outCols.toTypedArray(), 1).apply { addRow(values.toTypedArray()) }
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        return ParcelFileDescriptor.open(resolveFile(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
