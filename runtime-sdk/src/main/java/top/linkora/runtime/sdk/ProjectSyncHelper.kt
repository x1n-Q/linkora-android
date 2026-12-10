package top.linkora.runtime.sdk

import android.content.ContentResolver
import android.net.Uri
import top.linkora.module.contract.ContractJson
import java.io.File
import java.security.MessageDigest

data class ProjectManifestEntry(
    val path: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class ProjectSyncSummary(
    val copiedCount: Int,
    val skippedCount: Int,
    val deletedCount: Int,
    val totalFiles: Int,
)

/**
 * Incrementally synchronizes project files exposed by Linkora Core's
 * ProjectDocumentsProvider (`content://<core>.projects/<projectId>`) into the
 * runtime's private workspace directory.
 */
object ProjectSyncHelper {
    const val MAX_SYNC_FILES = 4_000
    const val MAX_SINGLE_FILE_BYTES = 32L * 1024L * 1024L

    fun syncFromProvider(
        resolver: ContentResolver,
        projectUriString: String,
        workDir: File,
        onProgress: (percent: Int, message: String) -> Unit = { _, _ -> },
    ): ProjectSyncSummary {
        val baseUri = Uri.parse(projectUriString)
        val manifestUri = baseUri.buildUpon().appendPath("manifest").build()
        val manifestJson = resolver.openInputStream(manifestUri)?.use { stream ->
            stream.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IllegalStateException("Could not open project manifest at $manifestUri")

        val entries = parseManifest(manifestJson)
        if (entries.size > MAX_SYNC_FILES) {
            throw IllegalStateException("Project exceeds maximum syncable file count ($MAX_SYNC_FILES).")
        }

        workDir.mkdirs()
        val expectedPaths = entries.map { it.path }.toSet()
        var copied = 0
        var skipped = 0
        var deleted = 0

        onProgress(5, "Comparing ${entries.size} project files...")

        // Remove files that no longer exist in the project
        if (workDir.exists()) {
            workDir.walkBottomUp().forEach { file ->
                if (file == workDir) return@forEach
                val rel = file.relativeTo(workDir).invariantSeparatorsPath
                if (rel.startsWith(".linkora-runtime")) return@forEach
                if (file.isFile && rel !in expectedPaths) {
                    if (file.delete()) deleted++
                } else if (file.isDirectory && file.listFiles().isNullOrEmpty()) {
                    file.delete()
                }
            }
        }

        val total = entries.size.coerceAtLeast(1)
        entries.forEachIndexed { index, entry ->
            val target = resolveSafeFile(workDir, entry.path)
            if (entry.sizeBytes > MAX_SINGLE_FILE_BYTES) {
                throw IllegalStateException("File '${entry.path}' exceeds 32 MB limit.")
            }
            val unchanged = target.isFile &&
                target.length() == entry.sizeBytes &&
                entry.sha256.isNotBlank() &&
                sha256File(target) == entry.sha256

            if (unchanged) {
                skipped++
            } else {
                target.parentFile?.mkdirs()
                val fileUri = baseUri.buildUpon()
                    .appendPath("file")
                    .appendQueryParameter("path", entry.path)
                    .build()
                resolver.openInputStream(fileUri)?.use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 16 * 1024)
                    }
                } ?: throw IllegalStateException("Could not read project file '${entry.path}'.")
                copied++
            }
            val pct = 10 + (((index + 1) * 85) / total)
            if (index == entries.lastIndex || index % 10 == 0) {
                onProgress(pct, "Synced ${index + 1}/${entries.size} files")
            }
        }

        onProgress(100, "Workspace ready ($copied updated, $skipped unchanged)")
        return ProjectSyncSummary(
            copiedCount = copied,
            skippedCount = skipped,
            deletedCount = deleted,
            totalFiles = entries.size,
        )
    }

    internal fun parseManifest(rawJson: String): List<ProjectManifestEntry> {
        val obj = ContractJson.parseObject(rawJson, maxChars = 4 * 1024 * 1024)
        @Suppress("UNCHECKED_CAST")
        val rawFiles = obj["files"] as? List<Map<String, Any?>> ?: emptyList()
        return rawFiles.map { item ->
            val path = normalizeRelativePath(item["path"] as? String ?: "")
            val sha = (item["sha256"] as? String).orEmpty()
            val size = (item["sizeBytes"] as? Number)?.toLong() ?: 0L
            ProjectManifestEntry(path = path, sha256 = sha, sizeBytes = size)
        }
    }

    internal fun normalizeRelativePath(raw: String): String {
        val clean = raw.replace('\\', '/').trim().removePrefix("/")
        require(clean.isNotBlank()) { "Empty relative path in manifest." }
        val segments = clean.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Path traversal rejected: '$raw'"
        }
        return segments.joinToString("/")
    }

    internal fun resolveSafeFile(root: File, relativePath: String): File {
        val normalized = normalizeRelativePath(relativePath)
        val rootCanonical = root.canonicalFile
        val target = File(rootCanonical, normalized).canonicalFile
        require(target.path.startsWith(rootCanonical.path + File.separator)) {
            "Resolved path escapes workspace root: '$relativePath'"
        }
        return target
    }

    fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
