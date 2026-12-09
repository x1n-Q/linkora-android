package top.linkora.mobile.pccontrol

import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.sqlite.SqliteFileImportResult
import top.linkora.mobile.sqlite.SqliteImportResult
import top.linkora.mobile.sqlite.SqlitePackUnavailableException
import top.linkora.mobile.sqlite.SqlitePathGuard
import top.linkora.mobile.sqlite.SqlitePolicyException
import top.linkora.mobile.sqlite.SqliteRepository
import top.linkora.mobile.sqlite.SqliteSqlImporter

internal sealed class SqlitePanelImportOutcome {
    data class SqlDump(val result: SqliteImportResult) : SqlitePanelImportOutcome()
    data class DatabaseFile(val result: SqliteFileImportResult) : SqlitePanelImportOutcome()
}

/**
 * Bounded, chunked `.sql` dump and binary `.db`/`.sqlite`/`.sqlite3` uploader
 * for remote SQLite imports over the authenticated Server Management panel.
 */
internal class PcControlSqliteImporter(
    private val repository: SqliteRepository,
    private val importDirectory: File,
) {
    private val sessions = mutableMapOf<String, ImportSession>()

    data class Upload(
        val id: String,
        val format: String,
        val receivedBytes: Long,
        val totalBytes: Long,
    )

    @Synchronized
    fun begin(
        kind: ProjectKind,
        database: String,
        fileName: String,
        totalBytes: Long,
        format: String = FORMAT_SQL,
        replace: Boolean = false,
        overwriteConfirmed: Boolean = false,
        confirmImport: Boolean = false,
    ): Upload {
        val normalizedFormat = format.trim().ifEmpty { FORMAT_SQL }
        require(normalizedFormat == FORMAT_SQL || normalizedFormat == FORMAT_SQLITE_FILE) {
            "Choose a supported SQLite import format (sql or sqlite_file)."
        }
        if (!confirmImport) {
            throw SqlitePolicyException(
                "Confirm SQLite import explicitly before uploading a file.",
            )
        }
        val cleanName: String
        val targetDatabase: String
        val tempExtension: String

        if (normalizedFormat == FORMAT_SQL) {
            cleanName = SqliteSqlImporter.validateFileName(fileName)
            require(totalBytes in 1..SqliteSqlImporter.MAX_IMPORT_BYTES) {
                "The SQL file must be smaller than ${SqliteSqlImporter.MAX_IMPORT_BYTES / 1_048_576L} MB."
            }
            // Fail fast if pack is unavailable or the project database path is invalid/missing.
            val verifiedTables = repository.listTables(kind = kind, relativePath = database)
            targetDatabase = verifiedTables.databasePath
            tempExtension = ".sql"
        } else {
            cleanName = SqliteSqlImporter.validateBinaryFileName(fileName)
            require(totalBytes in 1..SqliteSqlImporter.MAX_BINARY_IMPORT_BYTES) {
                "The SQLite database file must be smaller than ${SqliteSqlImporter.MAX_BINARY_IMPORT_BYTES / 1_048_576L} MB."
            }
            targetDatabase = SqlitePathGuard.normalizeRelativePath(
                rawPath = database,
                appendDefaultExtension = true,
            )
            val existingList = repository.listDatabases(kind)
            if (existingList.packInspection.state != RuntimePackState.Ready) {
                throw SqlitePackUnavailableException(existingList.packInspection)
            }
            val exists = existingList.databases.any { it.relativePath == targetDatabase }
            if (exists && !overwriteConfirmed) {
                throw SqlitePolicyException(
                    "Database $targetDatabase already exists. Confirm overwrite explicitly before uploading; " +
                        "Linkora will create a verified SQLite backup first.",
                )
            }
            tempExtension = ".db"
        }

        cleanupExpired()
        require(sessions.size < MAX_ACTIVE_SESSIONS) {
            "Too many SQLite imports are in progress. Try again shortly."
        }
        check(importDirectory.exists() || importDirectory.mkdirs()) {
            "The phone could not prepare temporary SQLite import storage."
        }
        val id = UUID.randomUUID().toString()
        val file = File(importDirectory, "$id$tempExtension")
        check(file.createNewFile()) { "The phone could not create the temporary SQLite import file." }
        sessions[id] = ImportSession(
            id = id,
            format = normalizedFormat,
            kind = kind,
            database = targetDatabase,
            fileName = cleanName,
            totalBytes = totalBytes,
            replace = replace,
            overwriteConfirmed = overwriteConfirmed,
            file = file,
            touchedAtMs = System.currentTimeMillis(),
        )
        return Upload(id = id, format = normalizedFormat, receivedBytes = 0L, totalBytes = totalBytes)
    }

