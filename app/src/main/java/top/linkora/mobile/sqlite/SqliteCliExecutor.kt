package top.linkora.mobile.sqlite

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class SqliteExecutionLimits(
    val timeoutMs: Long,
    val maxStdoutBytes: Int,
    val maxStderrBytes: Int,
    val maxRows: Int,
    val maxColumns: Int,
    val maxCellChars: Int,
    val busyTimeoutMs: Int,
) {
    companion object {
        val LOCAL = SqliteExecutionLimits(
            timeoutMs = 8_000L,
            maxStdoutBytes = 128 * 1024,
            maxStderrBytes = 16 * 1024,
            maxRows = 100,
            maxColumns = 32,
            maxCellChars = 240,
            busyTimeoutMs = 2_000,
        )

        val REMOTE = SqliteExecutionLimits(
            timeoutMs = 3_500L,
            maxStdoutBytes = 128 * 1024,
            maxStderrBytes = 16 * 1024,
            maxRows = 100,
            maxColumns = 32,
            maxCellChars = 180,
            busyTimeoutMs = 1_500,
        )
    }
}

data class SqliteRawResult(
    val columns: List<String>,
    val rows: List<List<String?>>,
    val truncated: Boolean,
    val durationMs: Long,
)

/**
 * Bounded process executor for the verified code-free SQLite CLI binary.
 *
 * Enforces:
 * - Bounded concurrency across callers ([maxConcurrentJobs])
 * - `-safe` mode always, plus `-readonly` when [SqliteAccessMode.ReadOnly]
 * - `-batch -bail -json` and `.timeout` for busy/locked databases
 * - Clean minimal environment with private `TMPDIR`/`SQLITE_TMPDIR`/`HOME`
 * - Hard execution timeout, bounded stdout/stderr, bounded rows/columns/cells
 * - Guaranteed subprocess destruction on timeout, cancellation, or error
 */
open class SqliteCliExecutor(
    private val maxConcurrentJobs: Int = DEFAULT_MAX_CONCURRENT_JOBS,
    private val acquireWaitMs: Long = DEFAULT_ACQUIRE_WAIT_MS,
) {
    private val permits = Semaphore(maxConcurrentJobs, true)

    fun execute(
        executable: File,
        databaseFile: File,
        sql: String,
        mode: SqliteAccessMode,
        tempDirectory: File,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ): SqliteRawResult {
        val acquired = try {
            permits.tryAcquire(acquireWaitMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        }
        if (!acquired) {
            throw SqliteBusyException("Too many SQLite operations are running. Try again shortly.")
        }

        val startedNs = System.nanoTime()
        var process: Process? = null
        try {
            if (!tempDirectory.isDirectory) {
                tempDirectory.mkdirs()
            }
            val command = buildList {
                add(executable.absolutePath)
                add("-safe")
                if (mode == SqliteAccessMode.ReadOnly) {
                    add("-readonly")
                }
                add("-batch")
                add("-bail")
                add("-json")
                add("-cmd")
                add(".timeout ${limits.busyTimeoutMs}")
                add(databaseFile.absolutePath)
            }

            val builder = ProcessBuilder(command)
            databaseFile.parentFile?.takeIf(File::isDirectory)?.let { builder.directory(it) }
            builder.environment().apply {
                clear()
                put("TMPDIR", tempDirectory.absolutePath)
                put("SQLITE_TMPDIR", tempDirectory.absolutePath)
                put("HOME", tempDirectory.absolutePath)
            }

            val startedProcess = builder.start()
            process = startedProcess

            val stdoutCapture = BoundedStreamCapture(limits.maxStdoutBytes)
            val stderrCapture = BoundedStreamCapture(limits.maxStderrBytes)

            val stdoutReader = thread(name = "sqlite-stdout", isDaemon = true) {
                stdoutCapture.drain(startedProcess.inputStream) {
                    destroyProcess(startedProcess)
                }
            }
            val stderrReader = thread(name = "sqlite-stderr", isDaemon = true) {
                stderrCapture.drain(startedProcess.errorStream) {}
            }

            try {
                startedProcess.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(sql)
                    if (!sql.endsWith('\n')) {
                        writer.write("\n")
                    }
                    writer.flush()
                }
            } catch (_: Exception) {
                // Process may exit early on readonly/open failure; rely on exit code + stderr.
            }

            val finished = try {
                startedProcess.waitFor(limits.timeoutMs, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                destroyProcess(startedProcess)
                stdoutReader.join(500)
                stderrReader.join(500)
                Thread.currentThread().interrupt()
                throw interrupted
            }

            if (!finished) {
                destroyProcess(startedProcess)
                stdoutReader.join(500)
                stderrReader.join(500)
                throw SqliteTimeoutException(
                    "SQLite query timed out after ${limits.timeoutMs} ms.",
                )
            }

            stdoutReader.join(1_000)
            stderrReader.join(1_000)

            val durationMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
            if (stdoutCapture.overflowed) {
                throw SqliteQueryException(
                    "Query output exceeded the ${limits.maxStdoutBytes / 1024} KB limit. Add a LIMIT clause.",
                )
            }

            val exitCode = startedProcess.exitValue()
            val stderrText = stderrCapture.text().trim()
            if (exitCode != 0) {
                throw mapExecutionError(stderrText, exitCode, mode)
            }

            val stdoutText = stdoutCapture.text()
            return parseJsonResultSets(
                stdout = stdoutText,
                limits = limits,
                durationMs = durationMs,
            )
        } finally {
            process?.let(::destroyProcess)
            permits.release()
        }
    }

    /**
     * Streams a pre-validated SQL script file into the verified SQLite CLI
     * without loading the entire dump into memory. Always uses `-safe -batch -bail`.
     */
    fun executeScriptFile(
        executable: File,
        databaseFile: File,
        scriptFile: File,
        tempDirectory: File,
        timeoutMs: Long = DEFAULT_IMPORT_TIMEOUT_MS,
        busyTimeoutMs: Int = SqliteExecutionLimits.LOCAL.busyTimeoutMs,
        maxStderrBytes: Int = SqliteExecutionLimits.LOCAL.maxStderrBytes,
    ): Long {
        val acquired = try {
            permits.tryAcquire(acquireWaitMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        }
        if (!acquired) {
            throw SqliteBusyException("Too many SQLite operations are running. Try again shortly.")
        }

        val startedNs = System.nanoTime()
        var process: Process? = null
        try {
            if (!tempDirectory.isDirectory) {
                tempDirectory.mkdirs()
            }
            val command = listOf(
                executable.absolutePath,
                "-safe",
                "-batch",
                "-bail",
                "-cmd",
                ".timeout $busyTimeoutMs",
                databaseFile.absolutePath,
            )
            val builder = ProcessBuilder(command)
            databaseFile.parentFile?.takeIf(File::isDirectory)?.let { builder.directory(it) }
            builder.environment().apply {
                clear()
                put("TMPDIR", tempDirectory.absolutePath)
                put("SQLITE_TMPDIR", tempDirectory.absolutePath)
                put("HOME", tempDirectory.absolutePath)
            }

            val startedProcess = builder.start()
            process = startedProcess

            val stderrCapture = BoundedStreamCapture(maxStderrBytes)
            val stdoutDrain = thread(name = "sqlite-import-stdout", isDaemon = true) {
                runCatching {
                    startedProcess.inputStream.use { input ->
                        val sink = ByteArray(4_096)
                        while (input.read(sink) > 0) {
                            // Drain stdout so sqlite3 never blocks on a full pipe.
                        }
                    }
                }
            }
            val stderrReader = thread(name = "sqlite-import-stderr", isDaemon = true) {
                stderrCapture.drain(startedProcess.errorStream) {}
            }

            val stdinWriter = thread(name = "sqlite-import-stdin", isDaemon = true) {
                runCatching {
                    startedProcess.outputStream.use { out ->
                        scriptFile.inputStream().use { input ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                            }
                            out.flush()
                        }
                    }
                }
            }

            val finished = try {
                startedProcess.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                destroyProcess(startedProcess)
                stdinWriter.join(500)
                stdoutDrain.join(500)
                stderrReader.join(500)
                Thread.currentThread().interrupt()
                throw interrupted
            }

            if (!finished) {
                destroyProcess(startedProcess)
                stdinWriter.join(500)
                stdoutDrain.join(500)
                stderrReader.join(500)
                throw SqliteTimeoutException(
                    "SQLite import timed out after ${timeoutMs / 1000} seconds.",
                )
            }

            stdinWriter.join(1_000)
            stdoutDrain.join(1_000)
            stderrReader.join(1_000)

            val durationMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
            val exitCode = startedProcess.exitValue()
            if (exitCode != 0) {
                throw mapExecutionError(stderrCapture.text().trim(), exitCode, SqliteAccessMode.ReadWrite)
            }
            return durationMs
        } finally {
            process?.let(::destroyProcess)
            permits.release()
        }
    }

    /**
     * Creates a consistent snapshot of [sourceDatabase] at [destinationBackup]
     * using SQLite's native Online Backup API (`.backup`), safely handling
     * active WAL/SHM state and concurrent readers without raw file copies.
     */
    open fun backupDatabase(
        executable: File,
        sourceDatabase: File,
        destinationBackup: File,
        tempDirectory: File,
        timeoutMs: Long = DEFAULT_IMPORT_TIMEOUT_MS,
        busyTimeoutMs: Int = SqliteExecutionLimits.LOCAL.busyTimeoutMs,
    ): Long = runOnlineBackupCommand(
        executable = executable,
        targetDatabase = sourceDatabase,
        dotCommand = ".backup",
        operandFile = destinationBackup,
        tempDirectory = tempDirectory,
        timeoutMs = timeoutMs,
        busyTimeoutMs = busyTimeoutMs,
    )

    /**
     * Restores [sourceBackupOrStaged] into [targetDatabase] using SQLite's
     * native Online Backup API (`.restore`), applying SQLite's own locking and
     * WAL/journal transaction engine without deleting WAL/SHM files manually.
     */
    open fun restoreDatabase(
        executable: File,
        targetDatabase: File,
        sourceBackupOrStaged: File,
        tempDirectory: File,
        timeoutMs: Long = DEFAULT_IMPORT_TIMEOUT_MS,
        busyTimeoutMs: Int = SqliteExecutionLimits.LOCAL.busyTimeoutMs,
    ): Long = runOnlineBackupCommand(
        executable = executable,
        targetDatabase = targetDatabase,
        dotCommand = ".restore",
        operandFile = sourceBackupOrStaged,
        tempDirectory = tempDirectory,
        timeoutMs = timeoutMs,
        busyTimeoutMs = busyTimeoutMs,
    )

    /**
     * Verifies [databaseFile] using `PRAGMA integrity_check;` in `-safe -readonly`
     * mode and throws [SqliteQueryException] if SQLite reports any error.
     */
    open fun checkIntegrity(
        executable: File,
        databaseFile: File,
        tempDirectory: File,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ) {
        val result = execute(
            executable = executable,
            databaseFile = databaseFile,
            sql = "PRAGMA integrity_check;",
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDirectory,
            limits = limits,
        )
        val status = result.rows.firstOrNull()?.firstOrNull()?.trim()
        if (!status.equals("ok", ignoreCase = true) || result.rows.size != 1) {
            throw SqliteQueryException(
                "SQLite integrity check failed: ${status ?: "empty integrity result"}.",
            )
        }
    }

    private fun runOnlineBackupCommand(
        executable: File,
        targetDatabase: File,
        dotCommand: String,
        operandFile: File,
        tempDirectory: File,
        timeoutMs: Long,
        busyTimeoutMs: Int,
    ): Long {
        val operandPath = operandFile.canonicalPath
        if (operandPath.any { it == '\u0000' || it == '\n' || it == '\r' || it == '\'' || it == '"' || it.isISOControl() }) {
            throw SqlitePathException("Backup or restore path contains unsupported characters.")
        }

        val acquired = try {
            permits.tryAcquire(acquireWaitMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        }
        if (!acquired) {
            throw SqliteBusyException("Too many SQLite operations are running. Try again shortly.")
        }

        val startedNs = System.nanoTime()
        var process: Process? = null
        try {
            if (!tempDirectory.isDirectory) {
                tempDirectory.mkdirs()
            }
            val command = listOf(
                executable.absolutePath,
                "-batch",
                "-bail",
                "-cmd",
                ".timeout $busyTimeoutMs",
                targetDatabase.absolutePath,
                "$dotCommand '$operandPath'",
            )
            val builder = ProcessBuilder(command)
            targetDatabase.parentFile?.takeIf(File::isDirectory)?.let { builder.directory(it) }
            builder.environment().apply {
                clear()
                put("TMPDIR", tempDirectory.absolutePath)
                put("SQLITE_TMPDIR", tempDirectory.absolutePath)
                put("HOME", tempDirectory.absolutePath)
            }

            val startedProcess = builder.start()
            process = startedProcess
            val stderrCapture = BoundedStreamCapture(SqliteExecutionLimits.LOCAL.maxStderrBytes)
            val stdoutDrain = thread(name = "sqlite-backup-stdout", isDaemon = true) {
                runCatching {
                    startedProcess.inputStream.use { input ->
                        val sink = ByteArray(4_096)
                        while (input.read(sink) > 0) {
                            // Drain stdout
                        }
                    }
                }
            }
            val stderrReader = thread(name = "sqlite-backup-stderr", isDaemon = true) {
                stderrCapture.drain(startedProcess.errorStream) {}
            }
            runCatching { startedProcess.outputStream.close() }

            val finished = try {
                startedProcess.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                destroyProcess(startedProcess)
                stdoutDrain.join(500)
                stderrReader.join(500)
                Thread.currentThread().interrupt()
                throw interrupted
            }

            if (!finished) {
                destroyProcess(startedProcess)
                stdoutDrain.join(500)
                stderrReader.join(500)
                throw SqliteTimeoutException("SQLite $dotCommand timed out after ${timeoutMs / 1000} seconds.")
            }

            stdoutDrain.join(1_000)
            stderrReader.join(1_000)

            val durationMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
            val exitCode = startedProcess.exitValue()
            if (exitCode != 0) {
                throw mapExecutionError(stderrCapture.text().trim(), exitCode, SqliteAccessMode.ReadWrite)
            }
            return durationMs
        } finally {
            process?.let(::destroyProcess)
            permits.release()
        }
    }

    private fun destroyProcess(process: Process) {
        if (process.isAlive) {
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(150, TimeUnit.MILLISECONDS) && process.isAlive) {
                    process.destroyForcibly()
                    process.waitFor(250, TimeUnit.MILLISECONDS)
                }
            }
        }
    }

    private fun mapExecutionError(
        stderr: String,
        exitCode: Int,
        mode: SqliteAccessMode,
    ): SqliteException {
        val lower = stderr.lowercase()
        val clean = sanitizeStderr(stderr)
        return when {
            "database is locked" in lower ||
                "database table is locked" in lower ||
                "sqlite_busy" in lower ->
                SqliteBusyException("The SQLite database is busy or locked. Try again shortly.")
            "attempt to write a readonly database" in lower ->
                SqlitePolicyException(
                    if (mode == SqliteAccessMode.ReadOnly) {
                        "Read-only mode blocked a write operation. Enable writes explicitly to modify this database."
                    } else {
                        "This SQLite database file is read-only."
                    },
                )
            "not a database" in lower || "file is not a database" in lower ->
                SqliteQueryException("The selected file is not a valid SQLite database.")
            "cannot run attach in safe mode" in lower ->
                SqlitePolicyException("ATTACH and VACUUM are disabled in SQLite safe mode.")
            clean.isNotEmpty() ->
                SqliteQueryException(clean)
            else ->
                SqliteQueryException("SQLite exited with code $exitCode.")
        }
    }

    private fun sanitizeStderr(stderr: String): String = stderr
        .lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString(" ")
        .replace(Regex("\\s+"), " ")
        .take(300)

    private class BoundedStreamCapture(private val maxBytes: Int) {
        private val buffer = ByteArrayOutputStream()
        @Volatile var overflowed: Boolean = false
            private set

        fun drain(input: InputStream, onOverflow: () -> Unit) {
            val chunk = ByteArray(4_096)
            var total = 0
            try {
                input.use { stream ->
                    while (true) {
                        val read = stream.read(chunk)
                        if (read <= 0) break
                        val remaining = maxBytes - total
                        if (remaining > 0) {
                            val keep = minOf(read, remaining)
                            buffer.write(chunk, 0, keep)
                            total += keep
                        }
                        if (read > remaining) {
                            overflowed = true
                            onOverflow()
                            break
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream closed when subprocess terminated.
            }
        }

        fun text(): String = buffer.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_JOBS = 2
        const val DEFAULT_IMPORT_TIMEOUT_MS = 30_000L
        private const val DEFAULT_ACQUIRE_WAIT_MS = 250L

        internal fun parseJsonResultSets(
            stdout: String,
            limits: SqliteExecutionLimits,
            durationMs: Long,
        ): SqliteRawResult {
            val trimmed = stdout.trim()
            if (trimmed.isEmpty()) {
                return SqliteRawResult(
                    columns = emptyList(),
                    rows = emptyList(),
                    truncated = false,
                    durationMs = durationMs,
                )
            }
            val parser = OrderedJsonParser(trimmed)
            val resultSets = parser.parseTopLevelArrays()
            val selected = resultSets.lastOrNull { it.isNotEmpty() } ?: resultSets.lastOrNull().orEmpty()
            if (selected.isEmpty()) {
                return SqliteRawResult(
                    columns = emptyList(),
                    rows = emptyList(),
                    truncated = false,
                    durationMs = durationMs,
                )
            }

            val allColumns = LinkedHashSet<String>()
            for (rowObject in selected) {
                allColumns.addAll(rowObject.keys)
                if (allColumns.size > limits.maxColumns) break
            }
            var truncated = allColumns.size > limits.maxColumns
            val columns = allColumns.take(limits.maxColumns)

            val rows = mutableListOf<List<String?>>()
            for (rowObject in selected) {
                if (rows.size >= limits.maxRows) {
                    truncated = true
                    break
                }
                val row = columns.map { column ->
                    formatCell(rowObject[column], limits.maxCellChars)
                }
                rows += row
            }

            return SqliteRawResult(
                columns = columns,
                rows = rows,
                truncated = truncated,
                durationMs = durationMs,
            )
        }

        private fun formatCell(value: Any?, maxChars: Int): String? {
            if (value == null) return null
            val text = value.toString()
            return if (text.length > maxChars) {
                text.take(maxChars) + "..."
            } else {
                text
            }
        }
    }
}

/**
 * Minimal RFC 8259 JSON parser preserving exact object key order via
 * [LinkedHashMap] and supporting multiple consecutive top-level JSON arrays
 * emitted by `sqlite3 -json` for multi-statement batches.
 */
private class OrderedJsonParser(private val text: String) {
    private var pos = 0

    fun parseTopLevelArrays(): List<List<Map<String, Any?>>> {
        val arrays = mutableListOf<List<Map<String, Any?>>>()
        skipWhitespace()
        while (pos < text.length) {
            arrays += parseRowArray()
            skipWhitespace()
        }
        return arrays
    }

    private fun parseRowArray(): List<Map<String, Any?>> {
        expect('[')
        skipWhitespace()
        val rows = mutableListOf<Map<String, Any?>>()
        if (peek() == ']') {
            pos += 1
            return rows
        }
        while (true) {
            skipWhitespace()
            rows += parseObject()
            skipWhitespace()
            when (peek()) {
                ',' -> pos += 1
                ']' -> {
                    pos += 1
                    return rows
                }
                else -> throw SqliteQueryException("SQLite returned malformed JSON output.")
            }
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        skipWhitespace()
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') {
            pos += 1
            return map
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            val value = parseValue()
            map[key] = value
            skipWhitespace()
            when (peek()) {
                ',' -> pos += 1
                '}' -> {
                    pos += 1
                    return map
                }
                else -> throw SqliteQueryException("SQLite returned malformed JSON output.")
            }
        }
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        return when (peek()) {
            '"' -> parseString()
            '{' -> parseObject()
            '[' -> parseGenericArray()
            't' -> {
                expectLiteral("true")
                true
            }
            'f' -> {
                expectLiteral("false")
                false
            }
            'n' -> {
                expectLiteral("null")
                null
            }
            '-', in '0'..'9' -> parseNumber()
            else -> throw SqliteQueryException("SQLite returned malformed JSON output.")
        }
    }

    private fun parseGenericArray(): List<Any?> {
        expect('[')
        skipWhitespace()
        val items = mutableListOf<Any?>()
        if (peek() == ']') {
            pos += 1
            return items
        }
        while (true) {
            skipWhitespace()
            items += parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos += 1
                ']' -> {
                    pos += 1
                    return items
                }
                else -> throw SqliteQueryException("SQLite returned malformed JSON output.")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val out = StringBuilder()
        while (pos < text.length) {
            val c = text[pos++]
            when (c) {
                '"' -> return out.toString()
                '\\' -> {
                    if (pos >= text.length) {
                        throw SqliteQueryException("SQLite returned truncated JSON output.")
                    }
                    when (val esc = text[pos++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) {
                                throw SqliteQueryException("SQLite returned truncated JSON escape.")
                            }
                            val hex = text.substring(pos, pos + 4)
                            pos += 4
                            val code = hex.toIntOrNull(16)
                                ?: throw SqliteQueryException("SQLite returned invalid JSON escape.")
                            out.append(code.toChar())
                        }
                        else -> out.append(esc)
                    }
                }
                else -> out.append(c)
            }
        }
        throw SqliteQueryException("SQLite returned truncated JSON output.")
    }

    private fun parseNumber(): String {
        val start = pos
        if (peek() == '-') pos += 1
        while (pos < text.length && text[pos] in "0123456789.eE+-") {
            pos += 1
        }
        return text.substring(start, pos)
    }

    private fun expect(expected: Char) {
        if (pos >= text.length || text[pos] != expected) {
            throw SqliteQueryException("SQLite returned malformed JSON output.")
        }
        pos += 1
    }

    private fun expectLiteral(literal: String) {
        if (!text.startsWith(literal, pos)) {
            throw SqliteQueryException("SQLite returned malformed JSON output.")
        }
        pos += literal.length
    }

    private fun peek(): Char? = text.getOrNull(pos)

    private fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) {
            pos += 1
        }
    }
}
