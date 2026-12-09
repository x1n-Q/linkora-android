package top.linkora.mobile.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/** Read-only QA fixture provider used to exercise the Python module's real import flow. */
class RuntimeTestContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "Runtime QA fixtures are read-only." }
        val name = requireNotNull(uri.lastPathSegment).also {
            require(it.matches(Regex("[a-zA-Z0-9_-]{1,80}\\.py"))) { "Invalid fixture name." }
        }
        val root = File(requireNotNull(context).cacheDir, "runtime-test-content").canonicalFile
        val file = File(root, name).canonicalFile
        require(file.parentFile == root && file.isFile) { "Python QA fixture was not found." }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "text/x-python"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
