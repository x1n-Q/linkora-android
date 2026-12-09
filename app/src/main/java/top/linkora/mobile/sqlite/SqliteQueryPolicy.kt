package top.linkora.mobile.sqlite

enum class SqliteAccessMode {
    ReadOnly,
    ReadWrite,
}

/**
 * Validates SQL statements before invoking the verified SQLite CLI.
 *
 * Defense-in-depth alongside `-safe` and `-readonly`:
 * - Always rejects CLI dot-commands (`.shell`, `.open`, `.output`, `.load`, etc.),
 *   `ATTACH`, `DETACH`, `load_extension(...)`, and `VACUUM INTO ...`.
 * - Read-only mode permits only a single read-only query (`SELECT`, `WITH`,
 *   `EXPLAIN`, `VALUES`, or an allow-listed read-only `PRAGMA`).
 * - Read-write mode permits bounded standard SQL statements and transactions
 *   inside the selected project database file.
 */
object SqliteQueryPolicy {
    const val MAX_SQL_CHARS = 8_192
    const val MAX_WRITE_STATEMENTS = 20

    private val READ_ONLY_LEADING_KEYWORDS = setOf(
        "SELECT",
        "WITH",
        "EXPLAIN",
        "VALUES",
        "PRAGMA",
    )

    private val READ_ONLY_PRAGMAS = setOf(
        "APPLICATION_ID",
        "COMPILE_OPTIONS",
        "DATABASE_LIST",
        "ENCODING",
        "FOREIGN_KEY_LIST",
        "FOREIGN_KEYS",
        "FREELIST_COUNT",
        "INDEX_INFO",
        "INDEX_LIST",
        "INDEX_XINFO",
        "INTEGRITY_CHECK",
        "JOURNAL_MODE",
        "PAGE_COUNT",
        "PAGE_SIZE",
        "QUICK_CHECK",
        "SCHEMA_VERSION",
        "SQLITE_VERSION",
        "TABLE_INFO",
        "TABLE_LIST",
        "TABLE_XINFO",
        "USER_VERSION",
    )

    private val FORBIDDEN_IN_READ_ONLY = setOf(
        "INSERT",
        "UPDATE",
        "DELETE",
        "REPLACE",
        "CREATE",
        "ALTER",
        "DROP",
        "VACUUM",
        "REINDEX",
        "ANALYZE",
        "BEGIN",
        "COMMIT",
        "END",
        "ROLLBACK",
        "SAVEPOINT",
        "RELEASE",
        "ATTACH",
        "DETACH",
    )

    private val ALWAYS_FORBIDDEN_KEYWORDS = setOf(
        "ATTACH",
        "DETACH",
    )

    fun validate(rawSql: String, mode: SqliteAccessMode): String {
        val trimmed = rawSql.trim()
        if (trimmed.isEmpty()) {
            throw SqlitePolicyException("Enter a SQL query.")
        }
        if (trimmed.length > MAX_SQL_CHARS) {
            throw SqlitePolicyException("SQL query exceeds the $MAX_SQL_CHARS character limit.")
        }
        if ('\u0000' in trimmed) {
            throw SqlitePolicyException("SQL query contains invalid control characters.")
        }
        if (trimmed.lineSequence().any { it.trimStart().startsWith('.') }) {
            throw SqlitePolicyException("SQLite CLI dot-commands are disabled for safety.")
        }

        val statements = splitStatements(tokenize(trimmed))
        if (statements.isEmpty()) {
            throw SqlitePolicyException("Enter a SQL statement.")
        }

        if (mode == SqliteAccessMode.ReadOnly && statements.size > 1) {
            throw SqlitePolicyException("Read-only mode runs one SQL statement at a time.")
        }
        if (mode == SqliteAccessMode.ReadWrite && statements.size > MAX_WRITE_STATEMENTS) {
            throw SqlitePolicyException("Run at most $MAX_WRITE_STATEMENTS statements per request.")
        }

        for (statement in statements) {
            validateAlwaysForbidden(statement)
            if (mode == SqliteAccessMode.ReadOnly) {
                validateReadOnlyStatement(statement)
            }
        }
        return trimmed
    }

