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

    private fun validateAlwaysForbidden(tokens: List<Token>) {
        for (index in tokens.indices) {
            val token = tokens[index]
            if (token.kind == TokenKind.Word) {
                val upper = token.text.uppercase()
                if (upper in ALWAYS_FORBIDDEN_KEYWORDS) {
                    throw SqlitePolicyException("ATTACH and DETACH are disabled to keep queries inside this database.")
                }
                if (upper == "LOAD_EXTENSION" && tokens.getOrNull(index + 1)?.text == "(") {
                    throw SqlitePolicyException("load_extension is disabled.")
                }
                if (upper == "VACUUM") {
                    val hasInto = tokens.drop(index + 1).any {
                        it.kind == TokenKind.Word && it.text.equals("INTO", ignoreCase = true)
                    }
                    if (hasInto) {
                        throw SqlitePolicyException("VACUUM INTO is disabled to keep writes inside the project database.")
                    }
                }
            }
        }
    }

    private fun validateReadOnlyStatement(tokens: List<Token>) {
        val first = tokens.firstOrNull()
        if (first == null || first.kind != TokenKind.Word) {
            throw SqlitePolicyException("Read-only mode supports SELECT, WITH, EXPLAIN, VALUES, and read-only PRAGMA.")
        }
        val leading = first.text.uppercase()
        if (leading !in READ_ONLY_LEADING_KEYWORDS) {
            throw SqlitePolicyException(
                "Read-only mode blocks $leading statements. Enable writes explicitly to modify this database.",
            )
        }
        if (leading == "PRAGMA") {
            if (tokens.any { it.kind == TokenKind.Symbol && it.text == "=" }) {
                throw SqlitePolicyException("PRAGMA assignments are disabled in read-only mode.")
            }
            val pragmaTarget = extractPragmaName(tokens)
                ?: throw SqlitePolicyException("Unsupported PRAGMA in read-only mode.")
            if (pragmaTarget.uppercase() !in READ_ONLY_PRAGMAS) {
                throw SqlitePolicyException("PRAGMA $pragmaTarget is not allowed in read-only mode.")
            }
            return
        }
        for (token in tokens) {
            if (token.kind == TokenKind.Word && token.text.uppercase() in FORBIDDEN_IN_READ_ONLY) {
                throw SqlitePolicyException(
                    "Read-only mode blocks ${token.text.uppercase()} statements. Enable writes explicitly to modify this database.",
                )
            }
        }
    }

    private fun extractPragmaName(tokens: List<Token>): String? {
        // Supports: PRAGMA name, PRAGMA name(...), PRAGMA main.name, PRAGMA main.name(...)
        val second = tokens.getOrNull(1) ?: return null
        if (second.kind != TokenKind.Word) return null
        val third = tokens.getOrNull(2)
        return if (third?.kind == TokenKind.Symbol && third.text == ".") {
            val fourth = tokens.getOrNull(3) ?: return null
            if (!second.text.equals("main", ignoreCase = true) || fourth.kind != TokenKind.Word) {
                null
            } else {
                fourth.text
            }
        } else {
            second.text
        }
    }

    private enum class TokenKind {
        Word,
        Quoted,
        Symbol,
        Semicolon,
    }

    private data class Token(val kind: TokenKind, val text: String)

    private fun splitStatements(tokens: List<Token>): List<List<Token>> {
        val statements = mutableListOf<List<Token>>()
        val current = mutableListOf<Token>()
        for (token in tokens) {
            if (token.kind == TokenKind.Semicolon) {
                if (current.isNotEmpty()) {
                    statements += current.toList()
                    current.clear()
                }
            } else {
                current += token
            }
        }
        if (current.isNotEmpty()) {
            statements += current.toList()
        }
        return statements
    }

    private fun tokenize(sql: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        val n = sql.length
        while (i < n) {
            val c = sql[i]
            when {
                c.isWhitespace() -> i += 1
                c == '-' && i + 1 < n && sql[i + 1] == '-' -> {
                    i += 2
                    while (i < n && sql[i] != '\n') i += 1
                }
                c == '/' && i + 1 < n && sql[i + 1] == '*' -> {
                    i += 2
                    var closed = false
                    while (i + 1 < n) {
                        if (sql[i] == '*' && sql[i + 1] == '/') {
                            i += 2
                            closed = true
                            break
                        }
                        i += 1
                    }
                    if (!closed) {
                        throw SqlitePolicyException("Unterminated block comment in SQL query.")
                    }
                }
                c == '\'' || c == '"' || c == '`' -> {
                    val quote = c
                    i += 1
                    val start = i
                    var closed = false
                    while (i < n) {
                        if (sql[i] == quote) {
                            if (i + 1 < n && sql[i + 1] == quote) {
                                i += 2
                            } else {
                                closed = true
                                i += 1
                                break
                            }
                        } else {
                            i += 1
                        }
                    }
                    if (!closed) {
                        throw SqlitePolicyException("Unterminated quoted string or identifier in SQL query.")
                    }
                    tokens += Token(TokenKind.Quoted, sql.substring(start, i - 1))
                }
                c == '[' -> {
                    i += 1
                    val start = i
                    while (i < n && sql[i] != ']') i += 1
                    if (i >= n) {
                        throw SqlitePolicyException("Unterminated bracket identifier in SQL query.")
                    }
                    tokens += Token(TokenKind.Quoted, sql.substring(start, i))
                    i += 1
                }
                c == ';' -> {
                    tokens += Token(TokenKind.Semicolon, ";")
                    i += 1
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (sql[i].isLetterOrDigit() || sql[i] == '_')) i += 1
                    tokens += Token(TokenKind.Word, sql.substring(start, i))
                }
                else -> {
                    tokens += Token(TokenKind.Symbol, c.toString())
                    i += 1
                }
            }
        }
        return tokens
    }
}
