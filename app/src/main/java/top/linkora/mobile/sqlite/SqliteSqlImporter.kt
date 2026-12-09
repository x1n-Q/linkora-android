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

        output.write("PRAGMA foreign_keys = OFF;\n")
        output.write("BEGIN IMMEDIATE;\n")
        for (drop in dropStatements) {
            output.write(drop)
            if (!drop.endsWith(';')) output.write(";")
            output.write("\n")
        }

        readStatements(input) { rawStatement ->
            if (rawStatement.lineSequence().any { it.trimStart().startsWith('.') }) {
                throw SqlitePolicyException("SQLite CLI dot-commands are disabled during SQL import.")
            }
            val words = extractWordsAndCalls(rawStatement)
            if (words.isEmpty()) {
                return@readStatements
            }
            validateImportStatementSafety(words)

            val collapsed = words.joinToString(" ") { it.text.uppercase(Locale.US) }
            if (collapsed in TRANSACTION_WRAPPERS) {
                skipped += 1
                return@readStatements
            }
            if (words[0].text.equals("PRAGMA", ignoreCase = true) &&
                words.getOrNull(1)?.text.equals("FOREIGN_KEYS", ignoreCase = true)
            ) {
                skipped += 1
                return@readStatements
            }

            if (executed >= MAX_STATEMENTS) {
                throw SqlitePolicyException("The SQL file exceeds the $MAX_STATEMENTS statement limit.")
            }
            output.write(rawStatement)
            output.write(";\n")
            executed += 1
        }

        if (executed == 0 && dropStatements.isEmpty()) {
            throw SqliteQueryException("The selected .sql file contains no SQL statements to import.")
        }

        output.write("COMMIT;\n")
        output.write("PRAGMA foreign_keys = ON;\n")
        output.flush()
        return SqlitePreparedImportStats(statements = executed, skippedStatements = skipped)
    }

    private fun validateImportStatementSafety(tokens: List<WordToken>) {
        for (index in tokens.indices) {
            val upper = tokens[index].text.uppercase(Locale.US)
            if (upper == "ATTACH" || upper == "DETACH") {
                throw SqlitePolicyException("ATTACH and DETACH are disabled during SQL import.")
            }
            if (upper == "LOAD_EXTENSION" && tokens[index].followedByParen) {
                throw SqlitePolicyException("load_extension is disabled during SQL import.")
            }
            if (upper == "VACUUM") {
                val hasInto = tokens.drop(index + 1).any { it.text.equals("INTO", ignoreCase = true) }
                if (hasInto) {
                    throw SqlitePolicyException("VACUUM INTO is disabled during SQL import.")
                }
            }
            if (upper == "PRAGMA") {
                val target = tokens.getOrNull(index + 1)?.text?.uppercase(Locale.US)
                if (target == "WRITABLE_SCHEMA") {
                    throw SqlitePolicyException("PRAGMA writable_schema is disabled during SQL import.")
                }
            }
        }
    }

    /**
     * Streams SQL statements from [reader], respecting SQLite string/identifier
     * quoting (`''`, `""`, `` `` ``, `[...]`), `--` and `/* ... */` comments,
     * and `CREATE TRIGGER ... BEGIN ... END;` compound bodies.
     */
    internal fun readStatements(reader: Reader, consume: (String) -> Unit) {
        val buffered = if (reader is BufferedReader) reader else BufferedReader(reader)
        val input = PushbackReader(buffered, 2)
        val statement = StringBuilder()
        var quote: Char? = null
        var inBracket = false
        var lineComment = false
        var blockComment = false
        var seenFirstLine = false

        // Track CREATE [TEMP|TEMPORARY] TRIGGER ... BEGIN ... END;
        val headWords = mutableListOf<String>()
        val currentWord = StringBuilder()
        var inTriggerHeader = false
        var triggerDepth = 0

        fun flushWord() {
            if (currentWord.isEmpty()) return
            val upper = currentWord.toString().uppercase(Locale.US)
            currentWord.setLength(0)
            if (headWords.size < 4) {
                headWords += upper
                if ((headWords.size >= 2 && headWords[0] == "CREATE" && headWords[1] == "TRIGGER") ||
                    (headWords.size >= 3 && headWords[0] == "CREATE" &&
                        (headWords[1] == "TEMP" || headWords[1] == "TEMPORARY") &&
                        headWords[2] == "TRIGGER")
                ) {
                    inTriggerHeader = true
                }
            }
            if (inTriggerHeader) {
                when (upper) {
                    "BEGIN" -> triggerDepth += 1
                    "CASE" -> if (triggerDepth > 0) triggerDepth += 1
                    "END" -> if (triggerDepth > 0) triggerDepth -= 1
                }
            }
        }

        fun append(ch: Char) {
            if (ch == '\u0000') {
                throw SqlitePolicyException("The SQL file contains invalid NUL bytes.")
            }
            statement.append(ch)
            if (statement.length > MAX_STATEMENT_CHARS) {
                throw SqlitePolicyException(
                    "One SQL statement exceeds the ${MAX_STATEMENT_CHARS / 1_048_576} MB limit.",
                )
            }
        }

        fun emit() {
            flushWord()
            val sql = statement.toString().trim()
            statement.setLength(0)
            headWords.clear()
            inTriggerHeader = false
            triggerDepth = 0
            if (sql.isNotEmpty()) consume(sql)
        }

        while (true) {
            val code = input.read()
            if (code < 0) break
            var ch = code.toChar()

            // Strip UTF-8 BOM if present at start of file
            if (!seenFirstLine) {
                seenFirstLine = true
                if (ch == '\uFEFF') continue
            }

            if (lineComment) {
                if (ch == '\n' || ch == '\r') {
                    lineComment = false
                    append('\n')
                }
                continue
            }
            if (blockComment) {
                if (ch == '*') {
                    val next = input.read()
                    if (next == '/'.code) {
                        blockComment = false
                        append(' ')
                    } else if (next >= 0) {
                        input.unread(next)
                    }
                }
                continue
            }
            if (inBracket) {
                append(ch)
                if (ch == ']') inBracket = false
                continue
            }
            if (quote != null) {
                append(ch)
                if (ch == quote) {
                    val next = input.read()
                    if (next == quote.code) {
                        append(next.toChar())
                    } else {
                        quote = null
                        if (next >= 0) input.unread(next)
                    }
                }
                continue
            }

            when {
                ch.isLetter() || ch == '_' -> {
                    currentWord.append(ch)
                    append(ch)
                }
                ch.isDigit() && currentWord.isNotEmpty() -> {
                    currentWord.append(ch)
                    append(ch)
                }
                else -> {
                    flushWord()
                    when (ch) {
                        '\'', '"', '`' -> {
                            quote = ch
                            append(ch)
                        }
                        '[' -> {
                            inBracket = true
                            append(ch)
                        }
                        ';' -> {
                            if (inTriggerHeader && triggerDepth > 0) {
                                append(';')
                            } else {
                                emit()
                            }
                        }
                        '-' -> {
                            val next = input.read()
                            if (next == '-'.code) {
                                lineComment = true
                            } else {
                                append(ch)
                                if (next >= 0) input.unread(next)
                            }
                        }
                        '/' -> {
                            val next = input.read()
                            if (next == '*'.code) {
                                blockComment = true
                            } else {
                                append(ch)
                                if (next >= 0) input.unread(next)
                            }
                        }
                        else -> append(ch)
                    }
                }
            }
        }
        flushWord()
        if (quote != null || inBracket || blockComment) {
            throw SqliteQueryException("The SQL file ends inside an unterminated quote or comment.")
        }
        if (inTriggerHeader && triggerDepth > 0) {
            throw SqliteQueryException("The SQL file ends inside an unfinished CREATE TRIGGER block.")
        }
        emit()
    }

    private data class WordToken(val text: String, val followedByParen: Boolean)

    private fun extractWordsAndCalls(sql: String): List<WordToken> {
        val tokens = mutableListOf<WordToken>()
        var i = 0
        val n = sql.length
        while (i < n) {
            val c = sql[i]
            when {
                c.isWhitespace() -> i += 1
                c == '\'' || c == '"' || c == '`' -> {
                    val q = c
                    i += 1
                    while (i < n) {
                        if (sql[i] == q) {
                            if (i + 1 < n && sql[i + 1] == q) i += 2 else {
                                i += 1
                                break
                            }
                        } else {
                            i += 1
                        }
                    }
                }
                c == '[' -> {
                    i += 1
                    while (i < n && sql[i] != ']') i += 1
                    if (i < n) i += 1
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (sql[i].isLetterOrDigit() || sql[i] == '_')) i += 1
                    val word = sql.substring(start, i)
                    var lookahead = i
                    while (lookahead < n && sql[lookahead].isWhitespace()) lookahead += 1
                    val followedByParen = lookahead < n && sql[lookahead] == '('
                    tokens += WordToken(word, followedByParen)
                }
                else -> i += 1
            }
        }
        return tokens
    }

    internal fun writeScriptToTempFile(
        sourceFile: File,
        tempDir: File,
        dropStatements: List<String>,
    ): Pair<File, SqlitePreparedImportStats> {
        if (!tempDir.isDirectory) {
            check(tempDir.mkdirs() || tempDir.isDirectory) {
                "Temporary SQLite import directory could not be created."
            }
        }
        val preparedFile = File.createTempFile("sqlite-import-", ".sql", tempDir)
        return try {
            val stats = sourceFile.bufferedReader(Charsets.UTF_8).use { reader ->
                BufferedWriter(preparedFile.writer(Charsets.UTF_8)).use { writer ->
                    prepareSanitizedScript(reader, writer, dropStatements)
                }
            }
            preparedFile to stats
        } catch (error: Throwable) {
            preparedFile.delete()
            throw error
        }
    }
}
