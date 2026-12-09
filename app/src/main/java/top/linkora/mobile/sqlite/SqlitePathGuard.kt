package top.linkora.mobile.sqlite

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

data class SqliteDatabaseEntry(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long,
)

data class ResolvedSqliteDatabase(
    val relativePath: String,
    val file: File,
)

data class SqliteBackupEntry(
    val name: String,
    val sizeBytes: Long,
    val createdAtEpochMs: Long,
)

/**
 * Enforces project-scoped storage boundaries for SQLite database files.
 *
 * Rejects absolute paths, path traversal, Windows separators, URI/drive prefixes,
 * hidden or ignored directories, sidecar files (-wal/-shm/-journal), and symlinks
 * at the project root, any intermediate directory, or the target file.
 */
object SqlitePathGuard {
    const val MAX_RELATIVE_PATH_CHARS = 160
    const val MAX_DEPTH = 6
    const val MAX_LISTED_DATABASES = 64
    private const val MAX_WALK_ENTRIES = 5_000

    private val ALLOWED_EXTENSIONS = setOf(".db", ".sqlite", ".sqlite3")
    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    private val IGNORED_DIRECTORIES = setOf("node_modules", ".git", ".linkora")
    private val SEGMENT_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

    fun normalizeRelativePath(
        rawPath: String,
        appendDefaultExtension: Boolean = false,
    ): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            throw SqlitePathException("Enter a database file name.")
        }
        if (trimmed.length > MAX_RELATIVE_PATH_CHARS) {
            throw SqlitePathException("Database path is too long.")
        }
        if (trimmed.any { it == '\u0000' || it.isISOControl() }) {
            throw SqlitePathException("Database path contains unsupported characters.")
        }
        if (trimmed.startsWith("/") || trimmed.endsWith("/") || '\\' in trimmed || ':' in trimmed) {
            throw SqlitePathException("Database path must stay inside the project folder.")
        }
        if ("//" in trimmed) {
            throw SqlitePathException("Database path must not contain empty folder segments.")
        }

        val rawSegments = trimmed.split('/')
        if (rawSegments.size > MAX_DEPTH) {
            throw SqlitePathException("Database path is nested too deeply.")
        }

        val normalizedSegments = rawSegments.mapIndexed { index, segment ->
            val isLeaf = index == rawSegments.lastIndex
            val candidate = if (isLeaf && appendDefaultExtension && '.' !in segment) {
                "$segment.db"
            } else {
                segment
            }
            if (candidate == "." || candidate == ".." || !SEGMENT_PATTERN.matches(candidate)) {
                throw SqlitePathException(
                    "Use letters, numbers, dots, hyphens, or underscores for database paths.",
                )
            }
            if (!isLeaf && candidate.lowercase() in IGNORED_DIRECTORIES) {
                throw SqlitePathException("That project folder is reserved.")
            }
            candidate
        }

        val leafLower = normalizedSegments.last().lowercase()
        if (SIDECAR_SUFFIXES.any { leafLower.endsWith(it) }) {
            throw SqlitePathException("Select the main SQLite database file, not a journal or WAL sidecar.")
        }
        if (ALLOWED_EXTENSIONS.none { leafLower.endsWith(it) }) {
            throw SqlitePathException("Use a .db, .sqlite, or .sqlite3 file name.")
        }

        return normalizedSegments.joinToString("/")
    }

    fun resolveExistingDatabase(
        projectRoot: File,
        rawRelativePath: String,
    ): ResolvedSqliteDatabase {
        val normalized = normalizeRelativePath(rawRelativePath, appendDefaultExtension = false)
        val rootPath = projectRoot.toPath()
        if (Files.isSymbolicLink(rootPath) || !projectRoot.isDirectory) {
            throw SqlitePathException("Project database storage is not available yet.")
        }
        val canonicalRoot = projectRoot.canonicalFile
        var current = canonicalRoot
        val segments = normalized.split('/')
        for (index in segments.indices) {
            current = File(current, segments[index])
            val currentPath = current.toPath()
            if (Files.isSymbolicLink(currentPath)) {
                throw SqlitePathException("Symbolic links are not permitted for SQLite databases.")
            }
            if (!Files.exists(currentPath, LinkOption.NOFOLLOW_LINKS)) {
                throw SqlitePathException("That SQLite database does not exist in this project.")
            }
            if (index < segments.lastIndex && !Files.isDirectory(currentPath, LinkOption.NOFOLLOW_LINKS)) {
                throw SqlitePathException("Invalid database folder path.")
            }
        }
        val targetPath = current.toPath()
        if (!Files.isRegularFile(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            throw SqlitePathException("Select a regular SQLite database file.")
        }
        val canonicalTarget = current.canonicalFile
        requireContained(canonicalRoot, canonicalTarget)
        return ResolvedSqliteDatabase(relativePath = normalized, file = canonicalTarget)
    }

    fun prepareNewDatabase(
        projectRoot: File,
        rawRelativePath: String,
    ): ResolvedSqliteDatabase {
        val normalized = normalizeRelativePath(rawRelativePath, appendDefaultExtension = true)
        ensureNoSymlinkAncestors(projectRoot)
        if (projectRoot.exists() && !projectRoot.isDirectory) {
            throw SqlitePathException("Project storage path is not a folder.")
        }
        val canonicalRoot = projectRoot.canonicalFile
        val segments = normalized.split('/')
        var current = canonicalRoot
        for (index in 0 until segments.lastIndex) {
            current = File(current, segments[index])
            val currentPath = current.toPath()
            if (Files.isSymbolicLink(currentPath)) {
                throw SqlitePathException("Symbolic links are not permitted in project storage.")
            }
            if (Files.exists(currentPath, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isDirectory(currentPath, LinkOption.NOFOLLOW_LINKS)
            ) {
                throw SqlitePathException("A file already exists at that folder path.")
            }
            requireContained(canonicalRoot, current.canonicalFile)
        }
        val target = File(current, segments.last())
        val targetPath = target.toPath()
        if (Files.isSymbolicLink(targetPath) || Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            throw SqlitePathException("A database named $normalized already exists in this project.")
        }
        val canonicalTarget = target.canonicalFile
        requireContained(canonicalRoot, canonicalTarget)
        return ResolvedSqliteDatabase(relativePath = normalized, file = canonicalTarget)
    }

    fun listDatabases(projectRoot: File): List<SqliteDatabaseEntry> {
        val rootPath = projectRoot.toPath()
        if (Files.isSymbolicLink(rootPath) || !projectRoot.isDirectory) {
            return emptyList()
        }
        val canonicalRoot = projectRoot.canonicalFile
        val found = mutableListOf<SqliteDatabaseEntry>()
        var visited = 0

        fun walk(directory: File, relativePrefix: String, depth: Int) {
            if (depth > MAX_DEPTH || visited >= MAX_WALK_ENTRIES || found.size >= MAX_LISTED_DATABASES) {
                return
            }
            val children = directory.listFiles()?.sortedBy { it.name.lowercase() } ?: return
            for (child in children) {
                if (visited >= MAX_WALK_ENTRIES || found.size >= MAX_LISTED_DATABASES) {
                    return
                }
                visited += 1
                val childPath = child.toPath()
                if (Files.isSymbolicLink(childPath)) continue
                val name = child.name
                if (name.startsWith(".")) continue
                val relativePath = if (relativePrefix.isEmpty()) name else "$relativePrefix/$name"
                if (Files.isDirectory(childPath, LinkOption.NOFOLLOW_LINKS)) {
                    if (name.lowercase() in IGNORED_DIRECTORIES) continue
                    val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                    if (!isContained(canonicalRoot, canonicalChild)) continue
                    walk(canonicalChild, relativePath, depth + 1)
                } else if (Files.isRegularFile(childPath, LinkOption.NOFOLLOW_LINKS)) {
                    val normalized = runCatching {
                        normalizeRelativePath(relativePath, appendDefaultExtension = false)
                    }.getOrNull() ?: continue
                    val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                    if (!isContained(canonicalRoot, canonicalChild)) continue
                    found += SqliteDatabaseEntry(
                        relativePath = normalized,
                        name = name,
                        sizeBytes = canonicalChild.length(),
                        lastModifiedEpochMs = canonicalChild.lastModified(),
                    )
                }
            }
        }

        walk(canonicalRoot, "", 1)
        return found.sortedBy { it.relativePath.lowercase() }
    }

    fun resolveBackupDirectory(projectRoot: File): File {
        ensureNoSymlinkAncestors(projectRoot)
        if (projectRoot.exists() && !projectRoot.isDirectory) {
            throw SqlitePathException("Project storage path is not a folder.")
        }
        val canonicalRoot = projectRoot.canonicalFile
        val linkoraDir = File(canonicalRoot, ".linkora")
        if (Files.isSymbolicLink(linkoraDir.toPath())) {
            throw SqlitePathException("Symbolic links are not permitted in project metadata.")
        }
        val backupDir = File(linkoraDir, "sqlite-backups")
        if (Files.isSymbolicLink(backupDir.toPath())) {
            throw SqlitePathException("Symbolic links are not permitted for SQLite backups.")
        }
        requireContained(canonicalRoot, backupDir.canonicalFile)
        return backupDir
    }

    fun prepareBackupFile(projectRoot: File, normalizedRelativeDbPath: String): File {
        val backupDir = resolveBackupDirectory(projectRoot)
        if (!backupDir.isDirectory) {
            check(backupDir.mkdirs() || backupDir.isDirectory) {
                "The project SQLite backup folder could not be created."
            }
        }
        if (Files.isSymbolicLink(backupDir.toPath())) {
            throw SqlitePathException("Symbolic links are not permitted for SQLite backups.")
        }
        val safeStem = normalizedRelativeDbPath
            .replace('/', '_')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(80)
        val baseName = "$safeStem.${System.currentTimeMillis()}.bak.db"
        var candidate = File(backupDir, baseName)
        var counter = 1
        while (Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            candidate = File(backupDir, "$safeStem.${System.currentTimeMillis()}_$counter.bak.db")
            counter += 1
        }
        val canonicalBackupDir = backupDir.canonicalFile
        val canonicalCandidate = candidate.canonicalFile
        requireContained(canonicalBackupDir, canonicalCandidate)
        return canonicalCandidate
    }

    fun resolveExistingBackup(projectRoot: File, backupName: String): File {
        val clean = backupName.trim()
        if (!BACKUP_NAME_PATTERN.matches(clean) || !clean.endsWith(".bak.db")) {
            throw SqlitePathException("Choose a valid SQLite backup file.")
        }
        val backupDir = resolveBackupDirectory(projectRoot)
        if (!backupDir.isDirectory) {
            throw SqlitePathException("No SQLite backups exist for this project.")
        }
        val canonicalBackupDir = backupDir.canonicalFile
        val target = File(canonicalBackupDir, clean)
        val targetPath = target.toPath()
        if (Files.isSymbolicLink(targetPath) || !Files.isRegularFile(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            throw SqlitePathException("That SQLite backup is no longer available.")
        }
        val canonicalTarget = target.canonicalFile
        requireContained(canonicalBackupDir, canonicalTarget)
        return canonicalTarget
    }

    fun listBackups(projectRoot: File): List<SqliteBackupEntry> {
        val backupDir = runCatching { resolveBackupDirectory(projectRoot) }.getOrNull() ?: return emptyList()
        if (!backupDir.isDirectory) return emptyList()
        val canonicalBackupDir = backupDir.canonicalFile
        return canonicalBackupDir.listFiles()
            .orEmpty()
            .asSequence()
            .filter { child ->
                val path = child.toPath()
                !Files.isSymbolicLink(path) &&
                    Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
                    BACKUP_NAME_PATTERN.matches(child.name) &&
                    child.name.endsWith(".bak.db")
            }
            .sortedByDescending { it.lastModified() }
            .take(MAX_LISTED_BACKUPS)
            .map { file ->
                SqliteBackupEntry(
                    name = file.name,
                    sizeBytes = file.length(),
                    createdAtEpochMs = file.lastModified(),
                )
            }
            .toList()
    }

    private val BACKUP_NAME_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private const val MAX_LISTED_BACKUPS = 32

    private fun ensureNoSymlinkAncestors(directory: File) {
        var cursor: File? = directory.absoluteFile
        while (cursor != null) {
            val path = cursor.toPath()
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(path)) {
                    throw SqlitePathException("Symbolic links are not permitted in project storage.")
                }
                break
            }
            cursor = cursor.parentFile
        }
    }

    private fun requireContained(canonicalRoot: File, canonicalCandidate: File) {
        if (!isContained(canonicalRoot, canonicalCandidate)) {
            throw SqlitePathException("Database path escapes the authorized project folder.")
        }
    }

    private fun isContained(canonicalRoot: File, canonicalCandidate: File): Boolean {
        val rootPrefix = if (canonicalRoot.path.endsWith(File.separator)) {
            canonicalRoot.path
        } else {
            canonicalRoot.path + File.separator
        }
        return canonicalCandidate.path.startsWith(rootPrefix)
    }
}
