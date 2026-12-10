package top.linkora.mobile.platform

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.LinkoraModularContract
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Read-only ContentProvider exposing registered project trees to Generic
 * Runtime APKs strictly via temporary `FLAG_GRANT_READ_URI_PERMISSION`.
 *
 * URI layout:
 * - `content://<appId>.projects/<projectId>/manifest` -> JSON manifest of relative paths + SHA-256 + size
 * - `content://<appId>.projects/<projectId>/file?path=<relPath>` -> read-only file stream
 */
class ProjectDocumentsProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        val segments = uri.pathSegments
        return when (segments.getOrNull(1)) {
            "manifest" -> "application/json"
            "file" -> "application/octet-stream"
            else -> null
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("ProjectDocumentsProvider is strictly read-only.")
        }
        val segments = uri.pathSegments
        if (segments.size < 2) {
            throw FileNotFoundException("Malformed project URI: $uri")
        }
        val projectId = segments[0]
        val root = projectRoots[projectId]
            ?: throw FileNotFoundException("Unknown project '$projectId'.")

        return when (segments[1]) {
            "manifest" -> serveManifest(projectId, root)
            "file" -> {
                val relPath = uri.getQueryParameter("path")
                    ?: throw FileNotFoundException("Missing 'path' query parameter.")
                val target = resolveSafeChild(root, relPath)
                if (!target.isFile) throw FileNotFoundException("File not found: $relPath")
                ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("Unsupported project endpoint '${segments[1]}'.")
        }
    }

    private fun serveManifest(projectId: String, root: File): ParcelFileDescriptor {
        val json = buildManifestJson(projectId, root)
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }.start()
        return readEnd
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Read-only provider.")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read-only provider.")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Read-only provider.")

    companion object {
        private const val MAX_MANIFEST_FILES = 4_000
        private val projectRoots = ConcurrentHashMap<String, File>()

        fun authority(context: Context): String =
            context.packageName + LinkoraModularContract.PROJECT_PROVIDER_AUTHORITY_SUFFIX

        fun projectBaseUri(context: Context, projectId: String): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(projectId)
                .build()

        fun registerProjectRoot(projectId: String, rootDir: File) {
            require(projectId.isNotBlank() && !projectId.contains('/')) { "Invalid projectId." }
            projectRoots[projectId] = rootDir.canonicalFile
        }

        fun grantReadAccess(context: Context, runtimePackageName: String, projectId: String): Uri {
            val base = projectBaseUri(context, projectId)
            val manifestUri = base.buildUpon().appendPath("manifest").build()
            val fileUri = base.buildUpon().appendPath("file").build()
            context.grantUriPermission(runtimePackageName, base, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.grantUriPermission(runtimePackageName, manifestUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.grantUriPermission(runtimePackageName, fileUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            return base
        }

        internal fun resolveSafeChild(root: File, rawRelativePath: String): File {
            val clean = rawRelativePath.replace('\\', '/').trim().removePrefix("/")
            require(clean.isNotBlank()) { "Empty relative path." }
            val segments = clean.split('/')
            require(segments.none { it.isBlank() || it == "." || it == ".." }) {
                "Path traversal blocked: '$rawRelativePath'"
            }
            val canonicalRoot = root.canonicalFile
            val target = File(canonicalRoot, segments.joinToString("/")).canonicalFile
            require(target.path.startsWith(canonicalRoot.path + File.separator)) {
                "Path escapes project root: '$rawRelativePath'"
            }
            return target
        }

        internal fun buildManifestJson(projectId: String, root: File): String {
            val files = mutableListOf<Map<String, Any?>>()
            if (root.isDirectory) {
                val canonicalRoot = root.canonicalFile
                canonicalRoot.walkTopDown()
                    .onEnter { dir ->
                        val name = dir.name
                        dir == canonicalRoot || (name != ".git" && name != ".linkora-runtime")
                    }
                    .filter { it.isFile }
                    .take(MAX_MANIFEST_FILES)
                    .sortedBy { it.relativeTo(canonicalRoot).invariantSeparatorsPath }
                    .forEach { file ->
                        val rel = file.relativeTo(canonicalRoot).invariantSeparatorsPath
                        files.add(
                            linkedMapOf(
                                "path" to rel,
                                "sha256" to sha256(file),
                                "sizeBytes" to file.length(),
                            ),
                        )
                    }
            }
            val revision = computeRevision(files)
            return ContractJson.stringify(
                linkedMapOf(
                    "projectId" to projectId,
                    "revision" to revision,
                    "files" to files,
                ),
                maxChars = 4 * 1024 * 1024,
            )
        }

        private fun computeRevision(files: List<Map<String, Any?>>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.forEach { item ->
                md.update("${item["path"]}:${item["sha256"]}\n".toByteArray(Charsets.UTF_8))
            }
            return md.digest().take(8).joinToString("") { "%02x".format(it) }
        }

        private fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
