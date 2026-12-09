package top.linkora.mobile.pccontrol

import android.content.Context
import java.io.File
import java.io.PushbackReader
import java.io.RandomAccessFile
import java.io.Reader
import java.sql.Connection
import java.sql.DriverManager
import java.util.Locale
import java.util.Properties
import java.util.UUID
import top.linkora.mobile.mariadb.MariaDbCredentialStore

/** Bounded SQL-dump upload and import for the phone-hosted management panel. */
internal class PcControlDatabaseImporter(context: Context) {
    private val appContext = context.applicationContext
    private val importDirectory = File(appContext.cacheDir, "database-imports")
    private val sessions = mutableMapOf<String, ImportSession>()

    data class Upload(
        val id: String,
        val receivedBytes: Long,
        val totalBytes: Long,
    )

    data class Result(
        val fileName: String,
        val statements: Int,
        val skippedStatements: Int,
        val tableCount: Int,
    )

    @Synchronized
    fun begin(fileName: String, totalBytes: Long, replace: Boolean): Upload {
        requireAdditiveImport(replace)
        val safeName = fileName.trim()
        require(safeName.length in 1..180 && safeName.lowercase(Locale.US).endsWith(".sql")) {
            "Choose a MariaDB or MySQL .sql dump."
        }
        require(totalBytes in 1..MAX_IMPORT_BYTES) {
            "The SQL dump must be smaller than ${MAX_IMPORT_BYTES / 1_048_576} MB."
        }
        cleanupExpired()
        check(importDirectory.exists() || importDirectory.mkdirs()) {
            "The phone could not prepare temporary import storage."
        }
        val id = UUID.randomUUID().toString()
        val file = File(importDirectory, "$id.sql")
        check(file.createNewFile()) { "The phone could not create the import file." }
        sessions[id] = ImportSession(id, safeName, totalBytes, false, file, System.currentTimeMillis())
        return Upload(id, 0, totalBytes)
    }

    /** Runs a non-destructive additive `.sql` import from a bounded local file chosen on the phone. */
    fun importLocalFile(file: File, fileName: String): Result {
        val safeName = fileName.trim()
        require(safeName.length in 1..180 && safeName.lowercase(Locale.US).endsWith(".sql")) {
            "Choose a MariaDB or MySQL .sql dump."
        }
        require(file.isFile && file.length() in 1..MAX_IMPORT_BYTES) {
            "The SQL dump must be smaller than ${MAX_IMPORT_BYTES / 1_048_576} MB."
        }
        val session = ImportSession(
            id = "local",
            fileName = safeName,
            totalBytes = file.length(),
            replace = false,
            file = file,
            touchedAtMs = System.currentTimeMillis(),
        )
        return importSql(session)
    }

    @Synchronized
    fun append(id: String, offset: Long, bytes: ByteArray): Upload {
        val session = requireSession(id)
        require(bytes.isNotEmpty() && bytes.size <= MAX_CHUNK_BYTES) {
            "The SQL upload chunk is invalid."
        }
        require(offset == session.file.length()) {
            "The SQL upload arrived out of order. Start the import again."
        }
        require(offset + bytes.size <= session.totalBytes) {
            "The SQL upload is larger than the selected file."
        }
        RandomAccessFile(session.file, "rw").use { output ->
            output.seek(offset)
            output.write(bytes)
        }
        session.touchedAtMs = System.currentTimeMillis()
        return Upload(id, session.file.length(), session.totalBytes)
    }

    @Synchronized
    fun finish(id: String): Result {
        val session = requireSession(id)
        require(session.file.length() == session.totalBytes) {
            "The SQL upload is incomplete. Start the import again."
        }
        sessions.remove(id)
        return try {
            importSql(session)
        } finally {
            session.file.delete()
        }
    }

    private fun importSql(session: ImportSession): Result = openConnection().use { connection ->
        require(!session.replace) {
            "Replacing existing MariaDB tables is disabled until a complete verified backup and restore workflow is available."
        }
        connection.createStatement().use { it.execute("SET FOREIGN_KEY_CHECKS=0") }
        try {
            var executed = 0
            var skipped = 0
            session.file.bufferedReader(Charsets.UTF_8).use { input ->
                readStatements(input) { sql ->
                    val normalized = sql.trimStart().uppercase(Locale.US)
                    when {
                        normalized.startsWith("DELIMITER ") -> throw IllegalArgumentException(
                            "This dump uses DELIMITER routines, which are not supported yet.",
                        )
                        normalized.startsWith("CREATE DATABASE") ||
                            normalized.startsWith("DROP DATABASE") ||
                            normalized.startsWith("ALTER DATABASE") ||
                            normalized.startsWith("USE ") ||
                            normalized.startsWith("LOCK TABLES") ||
                            normalized.startsWith("UNLOCK TABLES") -> skipped += 1
                        else -> {
                            check(executed < MAX_STATEMENTS) {
                                "The SQL dump contains too many statements."
                            }
                            connection.createStatement().use { statement ->
                                statement.queryTimeout = STATEMENT_TIMEOUT_SECONDS
                                statement.execute(sql)
                            }
                            executed += 1
                        }
                    }
                }
            }
            Result(session.fileName, executed, skipped, countTables(connection))
        } finally {
            runCatching {
                connection.createStatement().use { it.execute("SET FOREIGN_KEY_CHECKS=1") }
            }
        }
    }

    private fun clearCurrentDatabase(connection: Connection) {
        val credentials = MariaDbCredentialStore.load(appContext)
        val objects = connection.prepareStatement(
            """
            SELECT TABLE_NAME, TABLE_TYPE
            FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = ?
            ORDER BY CASE WHEN TABLE_TYPE = 'VIEW' THEN 0 ELSE 1 END
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, credentials.database)
            statement.executeQuery().use { result ->
                buildList {
                    while (result.next()) add(result.getString(1) to result.getString(2))
                }
            }
        }
        objects.forEach { (name, type) ->
            val escaped = name.replace("`", "``")
            val objectType = if (type == "VIEW") "VIEW" else "TABLE"
            connection.createStatement().use { it.execute("DROP $objectType IF EXISTS `$escaped`") }
        }
    }

    private fun countTables(connection: Connection): Int {
        val credentials = MariaDbCredentialStore.load(appContext)
        return connection.prepareStatement(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE'",
        ).use { statement ->
            statement.setString(1, credentials.database)
            statement.executeQuery().use { result -> if (result.next()) result.getInt(1) else 0 }
        }
    }

    private fun openConnection(): Connection {
        val credentials = MariaDbCredentialStore.load(appContext)
        Class.forName("org.mariadb.jdbc.Driver")
        val properties = Properties().apply {
            setProperty("user", credentials.username)
            setProperty("password", credentials.password)
            setProperty("connectTimeout", "4000")
            setProperty("socketTimeout", "60000")
        }
        return DriverManager.getConnection(
            "jdbc:mariadb://${credentials.host}:${credentials.port}/${credentials.database}",
            properties,
        )
    }

    private fun requireSession(id: String): ImportSession = sessions[id]
        ?.takeIf { it.file.isFile }
        ?: throw IllegalArgumentException("This SQL import expired. Choose the file again.")

    private fun cleanupExpired() {
        val cutoff = System.currentTimeMillis() - SESSION_TTL_MS
        sessions.values.filter { it.touchedAtMs < cutoff }.forEach {
            sessions.remove(it.id)
            it.file.delete()
        }
        importDirectory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach(File::delete)
    }

    private data class ImportSession(
        val id: String,
        val fileName: String,
        val totalBytes: Long,
        val replace: Boolean,
        val file: File,
        var touchedAtMs: Long,
    )

    internal companion object {
        const val MAX_IMPORT_BYTES = 64L * 1_048_576
        const val MAX_CHUNK_BYTES = 96 * 1_024
        const val MAX_STATEMENT_CHARS = 12 * 1_048_576
        const val MAX_STATEMENTS = 100_000
        private const val STATEMENT_TIMEOUT_SECONDS = 60
        private const val SESSION_TTL_MS = 30 * 60 * 1_000L

        internal fun readStatements(reader: Reader, consume: (String) -> Unit) {
            val input = PushbackReader(reader.buffered(), 2)
            val statement = StringBuilder()
            var quote: Char? = null
            var lineComment = false
            var blockComment = false

            fun append(value: Char) {
                statement.append(value)
                require(statement.length <= MAX_STATEMENT_CHARS) {
                    "One SQL statement is larger than ${MAX_STATEMENT_CHARS / 1_048_576} MB."
                }
            }

            fun emit() {
                val sql = statement.toString().trim()
                statement.setLength(0)
                if (sql.isNotEmpty()) consume(sql)
            }

            while (true) {
                val code = input.read()
                if (code < 0) break
                val char = code.toChar()

                if (lineComment) {
                    if (char == '\n' || char == '\r') {
                        lineComment = false
                        append('\n')
                    }
                    continue
                }
                if (blockComment) {
                    if (char == '*') {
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
                if (quote != null) {
                    append(char)
                    if (char == '\\') {
                        val next = input.read()
                        if (next >= 0) append(next.toChar())
                        continue
                    }
                    if (char == quote) {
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

                when (char) {
                    '\'', '"', '`' -> {
                        quote = char
                        append(char)
                    }
                    ';' -> emit()
                    '#' -> lineComment = true
                    '-' -> {
                        val next = input.read()
                        if (next == '-'.code) lineComment = true else {
                            append(char)
                            if (next >= 0) input.unread(next)
                        }
                    }
                    '/' -> {
                        val next = input.read()
                        if (next == '*'.code) blockComment = true else {
                            append(char)
                            if (next >= 0) input.unread(next)
                        }
                    }
                    else -> append(char)
                }
            }
            require(quote == null && !blockComment) { "The SQL dump ends inside a quoted value or comment." }
            emit()
        }

        internal fun requireAdditiveImport(replace: Boolean) {
            require(!replace) {
                "Replacing existing MariaDB tables is disabled until a complete verified backup and restore workflow is available. Use additive import instead."
            }
        }
    }
}
