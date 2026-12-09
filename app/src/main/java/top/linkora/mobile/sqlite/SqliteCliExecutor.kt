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

