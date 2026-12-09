package top.linkora.mobile.sqlite

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.PushbackReader
import java.io.Reader
import java.io.Writer
import java.util.Locale

data class SqliteImportResult(
    val databasePath: String,
    val fileName: String,
    val statements: Int,
    val skippedStatements: Int,
    val tableCount: Int,
    val durationMs: Long,
    val backupName: String? = null,
)

data class SqliteFileImportResult(
    val databasePath: String,
    val fileName: String,
    val overwritten: Boolean,
    val backupName: String?,
    val tableCount: Int,
    val sizeBytes: Long,
    val durationMs: Long,
)

internal data class SqlitePreparedImportStats(
    val statements: Int,
    val skippedStatements: Int,
)

/**
 * Validates and transforms a `.sql` dump (including standard `sqlite3 .dump`
 * output with transactions and `CREATE TRIGGER ... BEGIN ... END;` blocks)
 * into a single atomic, safe SQLite import script.
 *
 * Security invariants:
 * - Rejects NUL bytes, CLI dot-commands (`.shell`, `.open`, `.load`, etc.),
 *   `ATTACH`, `DETACH`, `load_extension(...)`, `VACUUM INTO`, and
 *   `PRAGMA writable_schema`.
 * - Wraps optional object drops (`replace = true`) and all imported statements
 *   inside one atomic `BEGIN IMMEDIATE; ... COMMIT;` transaction so partial
 *   failures roll back cleanly without corrupting the existing database.
 */
object SqliteSqlImporter {
    const val MAX_IMPORT_BYTES = 16L * 1_048_576L
    const val MAX_BINARY_IMPORT_BYTES = 32L * 1_048_576L
    const val MAX_STATEMENTS = 50_000
    const val MAX_STATEMENT_CHARS = 2 * 1_048_576

    private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    fun validateBinaryFileName(fileName: String): String {
        val clean = fileName.trim()
        if (clean.isEmpty() || clean.length > 180 || '\u0000' in clean || '/' in clean || '\\' in clean) {
            throw SqlitePathException("Choose a valid SQLite database file.")
        }
        val lower = clean.lowercase(Locale.US)
        if (!lower.endsWith(".db") && !lower.endsWith(".sqlite") && !lower.endsWith(".sqlite3")) {
            throw SqlitePathException("Choose a .db, .sqlite, or .sqlite3 database file.")
        }
        return clean
    }

    fun validateSqliteBinaryFile(file: File, fileName: String): String {
        val clean = validateBinaryFileName(fileName)
        if (!file.isFile || file.length() < SQLITE_MAGIC_HEADER.size) {
            throw SqliteQueryException("The selected file is not a valid SQLite database.")
        }
        if (file.length() > MAX_BINARY_IMPORT_BYTES) {
            throw SqliteQueryException(
                "The SQLite database file must be smaller than ${MAX_BINARY_IMPORT_BYTES / 1_048_576L} MB.",
            )
        }
        val header = ByteArray(SQLITE_MAGIC_HEADER.size)
        file.inputStream().use { input ->
            val read = input.read(header)
            if (read != SQLITE_MAGIC_HEADER.size || !header.contentEquals(SQLITE_MAGIC_HEADER)) {
                throw SqliteQueryException("The selected file does not have a valid SQLite 3 file header.")
            }
        }
        return clean
    }

    private val TRANSACTION_WRAPPERS = setOf(
        "BEGIN",
        "BEGIN TRANSACTION",
        "BEGIN DEFERRED",
        "BEGIN DEFERRED TRANSACTION",
        "BEGIN IMMEDIATE",
        "BEGIN IMMEDIATE TRANSACTION",
        "BEGIN EXCLUSIVE",
        "BEGIN EXCLUSIVE TRANSACTION",
        "COMMIT",
        "COMMIT TRANSACTION",
        "END",
        "END TRANSACTION",
    )

    fun validateFileName(fileName: String): String {
        val clean = fileName.trim()
        if (clean.isEmpty() || clean.length > 180 || '\u0000' in clean || '/' in clean || '\\' in clean) {
            throw SqlitePathException("Choose a valid .sql file.")
        }
        if (!clean.lowercase(Locale.US).endsWith(".sql")) {
            throw SqlitePathException("Choose a SQLite .sql file.")
        }
        return clean
    }

    internal fun prepareSanitizedScript(
        input: Reader,
        output: Writer,
        dropStatements: List<String>,
    ): SqlitePreparedImportStats {
        var executed = 0
        var skipped = 0

