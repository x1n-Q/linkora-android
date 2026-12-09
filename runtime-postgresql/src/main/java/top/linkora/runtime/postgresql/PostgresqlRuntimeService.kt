package top.linkora.runtime.postgresql

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process as AndroidProcess
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleCapabilities
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.lang.Process as ChildProcess
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class PostgresqlRuntimeService : Service() {
    private val manager by lazy { PostgresqlProcessManager(this) }
    private val descriptor by lazy {
        LinkoraModuleDescriptor(
            id = "top.linkora.runtime.postgresql",
            name = "PostgreSQL Runtime",
            kind = LinkoraModuleKind.Runtime,
            version = BuildConfig.POSTGRESQL_VERSION,
            minimumHostApi = 1,
            maximumHostApi = 1,
            capabilities = setOf(
                "database.postgresql",
                LinkoraModuleCapabilities.RUNTIME_STATUS,
                LinkoraModuleCapabilities.RUNTIME_CONTROL,
            ),
        )
    }

    private val binder = object : ILinkoraRuntime.Stub() {
        override fun protocolVersion(): Int {
            authorizeCaller()
            return LinkoraPlatformContract.PROTOCOL_VERSION
        }

        override fun descriptor(): String {
            authorizeCaller()
            return LinkoraModuleWire.encodeDescriptor(descriptor)
        }

        override fun execute(request: String?): String {
            authorizeCaller()
            return runCatching {
                val fields = LinkoraModuleWire.decode(request.orEmpty())
                val result = when (fields["action"]) {
                    "start" -> {
                        promoteToStartedForeground("Starting PostgreSQL")
                        val started = manager.start(fields["port"]?.toIntOrNull(), fields["password"])
                        updateNotification("PostgreSQL is running on 127.0.0.1:${started["port"]}")
                        started
                    }
                    "stop" -> {
                        val stopped = manager.stop()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        stopped
                    }
                    "restart" -> {
                        promoteToStartedForeground("Restarting PostgreSQL")
                        manager.stop()
                        val started = manager.start(fields["port"]?.toIntOrNull(), fields["password"])
                        updateNotification("PostgreSQL is running on 127.0.0.1:${started["port"]}")
                        started
                    }
                    "status" -> manager.status()
                    "logs" -> mapOf("status" to "ok", "output" to manager.logs())
                    "sql" -> manager.executeSql(fields.required("query"))
                    "tool" -> manager.runTool(
                        fields.required("tool"),
                        fields["arguments"].orEmpty().takeIf(String::isNotEmpty)
                            ?.split('\n').orEmpty(),
                    )
                    "credentials" -> manager.credentials()
                    else -> error("Unsupported PostgreSQL action.")
                }
                LinkoraModuleWire.encode(result)
            }.getOrElse { errorResult(it.message ?: "PostgreSQL request failed.") }
        }

        override fun status(sessionId: String?): String {
            authorizeCaller()
            return LinkoraModuleWire.encode(manager.status())
        }

        override fun stop(sessionId: String?): String {
            authorizeCaller()
            return runCatching {
                val stopped = manager.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                LinkoraModuleWire.encode(stopped)
            }.getOrElse { errorResult(it.message ?: "PostgreSQL shutdown failed.") }
        }

    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                runCatching { manager.stop() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START_SERVER -> {
                val requestedPort = intent.getIntExtra(EXTRA_PORT, -1).takeIf { it > 0 }
                foreground("Starting PostgreSQL")
                Thread({
                    val outcome = runCatching { manager.start(requestedPort, null) }
                    val message = outcome.map { "PostgreSQL is running on 127.0.0.1:${it["port"]}" }
                        .getOrElse { "PostgreSQL failed to start" }
                    updateNotification(message)
                }, "postgresql-start").apply {
                    isDaemon = true
                    start()
                }
            }
            else -> {
                foreground("PostgreSQL runtime ready")
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = binder.takeIf {
        intent?.action == LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION
    }

    override fun onDestroy() {
        runCatching { manager.stop() }
        super.onDestroy()
    }

    private fun authorizeCaller() {
        if (Binder.getCallingUid() == AndroidProcess.myUid()) return
        check(checkCallingPermission(BuildConfig.LINKORA_MODULE_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED) {
            "The caller is not authorized to use the PostgreSQL runtime."
        }
    }

    private fun promoteToStartedForeground(message: String) {
        val keepAlive = Intent(this, PostgresqlRuntimeService::class.java).setAction(ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(keepAlive)
            } else {
                startService(keepAlive)
            }
        }
        runCatching { foreground(message) }
    }

    private fun foreground(message: String) {
        startForeground(NOTIFICATION_ID, notification(message))
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "PostgreSQL runtime", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("PostgreSQL Runtime")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun errorResult(message: String): String = LinkoraModuleWire.encode(
        mapOf("status" to "error", "message" to message.take(512)),
    )

    companion object {
        const val ACTION_START = "top.linkora.runtime.postgresql.START"
        const val ACTION_START_SERVER = "top.linkora.runtime.postgresql.START_SERVER"
        const val ACTION_STOP = "top.linkora.runtime.postgresql.STOP"
        const val EXTRA_PORT = "top.linkora.runtime.postgresql.EXTRA_PORT"
        private const val CHANNEL_ID = "postgresql-runtime"
        private const val NOTIFICATION_ID = 1807
    }
}

private class PostgresqlProcessManager(private val service: PostgresqlRuntimeService) {
    private val dataRoot = File(service.filesDir, "postgresql")
    private val dataDir = File(dataRoot, "data")
    private val payloadDir = File(dataRoot, "payload-${BuildConfig.POSTGRESQL_VERSION}")
    private val shareDir = File(payloadDir, "share")
    private val moduleLibDir = File(payloadDir, "lib")
    private val libraryDir = File(service.applicationInfo.nativeLibraryDir)
    private val passwordFile = File(dataRoot, "credentials")
    private val portFile = File(dataRoot, "port")
    private val logFile = File(dataRoot, "postgres.log")
    private var server: ChildProcess? = null
    private var runningPort: Int? = null
    private var currentPort: Int = portFile.takeIf(File::isFile)?.readText()?.trim()?.toIntOrNull() ?: DEFAULT_PORT
    private var outputThread: Thread? = null

    @Synchronized
    fun start(requestedPort: Int?, requestedPassword: String?): Map<String, String> {
        val port = requestedPort ?: currentPort
        require(port in MIN_PORT..MAX_PORT) { "Port must be between $MIN_PORT and $MAX_PORT." }
        server?.takeIf { it.isRunning() }?.let {
            check(runningPort == port) { "PostgreSQL is already running on port ${runningPort ?: currentPort}." }
            return mapOf("status" to "running", "host" to LOOPBACK, "port" to port.toString())
        }
        currentPort = port
        dataRoot.mkdirs()
        check(dataRoot.isDirectory) { "PostgreSQL private storage is unavailable." }
        ensurePayload()
        val major = BuildConfig.POSTGRESQL_VERSION.substringBefore('.')
        if (File(dataDir, "PG_VERSION").isFile) {
            val existingMajor = File(dataDir, "PG_VERSION").readText().trim().substringBefore('.')
            check(existingMajor == major) {
                "The stored database is PostgreSQL $existingMajor. Automatic major upgrades are disabled."
            }
            check(passwordFile.isFile) {
                "The database exists but its private credential file is missing; refusing to reset authentication."
            }
        } else {
            val password = validatePassword(requestedPassword ?: generatePassword())
            initialize(password)
            passwordFile.writeText(password)
            passwordFile.setReadable(false, false)
            passwordFile.setWritable(false, false)
            passwordFile.setReadable(true, true)
            passwordFile.setWritable(true, true)
        }
        portFile.writeText(port.toString())
        check(!serverIsRunning()) { "PostgreSQL is already running in another process." }
        rotateLog()
        val process = ProcessBuilder(
            executable("postgres"), "-D", dataDir.absolutePath,
            "-h", LOOPBACK, "-p", port.toString(),
            "-c", "unix_socket_directories=",
            "-c", "dynamic_library_path=${moduleLibDir.absolutePath}",
            "-c", "shared_buffers=16MB",
            "-c", "max_connections=20",
            "-c", "log_min_messages=warning",
        ).directory(dataRoot)
            .redirectErrorStream(true)
            .apply {
                environment().apply {
                    put("LINKORA_PGSHAREDIR", shareDir.absolutePath)
                    put("LINKORA_PGLIBDIR", moduleLibDir.absolutePath)
                    put("LINKORA_POSTGRES_EXEC", executable("postgres"))
                    put("LD_LIBRARY_PATH", moduleLibDir.absolutePath)
                    put("HOME", service.filesDir.absolutePath)
                    put("LANG", "C")
                }
            }
            .start()
        server = process
        runningPort = port
        outputThread = collectServerOutput(process.inputStream)
        repeat(120) {
            if (!process.isRunning()) {
                server = null
                runningPort = null
                error("PostgreSQL exited during startup: ${tailLog()}")
            }
            if (runToolInternal("pg_isready", listOf("-h", LOOPBACK, "-p", port.toString(), "-t", "1"), 3_000).exitCode == 0) {
                return mapOf(
                    "status" to "running",
                    "host" to LOOPBACK,
                    "port" to port.toString(),
                    "version" to BuildConfig.POSTGRESQL_VERSION,
                )
            }
            Thread.sleep(250)
        }
        stop()
        error("PostgreSQL did not become ready: ${tailLog()}")
    }

    @Synchronized
    fun stop(): Map<String, String> {
        val process = server
        val reader = outputThread
        if (process != null && process.isRunning()) {
            process.destroy()
            if (!process.waitFor(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                server = null
                runningPort = null
                outputThread = null
                runCatching { reader?.join(1_000) }
                error("PostgreSQL did not shut down gracefully.")
            }
            server = null
            runningPort = null
            outputThread = null
            runCatching { reader?.join(1_000) }
        } else if (serverIsRunning()) {
            runToolInternal("pg_ctl", listOf("-D", dataDir.absolutePath, "-m", "fast", "-w", "-t", "20", "stop"), 25_000)
        }
        return mapOf("status" to "stopped")
    }

    @Synchronized
    fun executeSql(query: String): Map<String, String> {
        require(query.isNotBlank() && query.length <= 24 * 1024) { "SQL query must contain 1 to 24576 characters." }
        check(serverIsRunning()) { "PostgreSQL is not running." }
        val trimmed = query.trim()
        val script = if (trimmed.endsWith(';')) "$trimmed\n" else "$trimmed;\n"
        val result = runToolInternal(
            "psql",
            listOf("-X", "-A", "-t", "-w", "-h", LOOPBACK, "-p", currentPort.toString(),
                "-U", USERNAME, "-d", DATABASE, "--set=ON_ERROR_STOP=1", "-f", "-"),
            SQL_TIMEOUT_MS,
            stdinText = script,
        )
        return mapOf(
            "status" to if (result.exitCode == 0) "ok" else "error",
            "exitCode" to result.exitCode.toString(),
            "output" to result.output.take(MAX_RESULT_CHARS),
        )
    }

    @Synchronized
    fun runTool(name: String, args: List<String>): Map<String, String> {
        require(name in ALLOWED_TOOLS) { "This PostgreSQL command is not enabled." }
        require(args.size <= 64 && args.all { it.length <= 4096 && it.none(Char::isISOControl) }) {
            "PostgreSQL tool arguments exceed the supported limit."
        }
        val result = runToolInternal(name, args, TOOL_TIMEOUT_MS)
        return mapOf("status" to if (result.exitCode == 0) "ok" else "error",
            "exitCode" to result.exitCode.toString(), "output" to result.output.take(MAX_RESULT_CHARS))
    }

    @Synchronized
    fun credentials(): Map<String, String> {
        check(passwordFile.isFile) { "Start PostgreSQL before requesting its credentials." }
        return mapOf("status" to "ok", "host" to LOOPBACK, "port" to currentPort.toString(),
            "username" to USERNAME, "database" to DATABASE, "password" to passwordFile.readText())
    }

    @Synchronized
    fun status(): Map<String, String> = mapOf(
        "status" to if (serverIsRunning()) "running" else "stopped",
        "version" to BuildConfig.POSTGRESQL_VERSION,
        "host" to LOOPBACK,
        "port" to currentPort.toString(),
        "dataDirectory" to dataDir.absolutePath,
        "pid" to server?.takeIf { it.isRunning() }?.let { readPid() }.orEmpty(),
    )

    @Synchronized
    fun logs(): String = logFile.takeIf(File::isFile)?.let { file ->
        runCatching { file.readText().takeLast(MAX_RESULT_CHARS) }.getOrDefault("")
    }.orEmpty()

    @Synchronized
    fun isRunning(): Boolean = server?.isRunning() == true

    private fun initialize(password: String) {
        require(!dataDir.exists()) { "PostgreSQL data directory exists without a valid cluster." }
        val temporaryPassword = File(dataRoot, ".init-password-${AndroidProcess.myPid()}")
        temporaryPassword.writeText(password)
        temporaryPassword.setReadable(false, false)
        temporaryPassword.setWritable(false, false)
        temporaryPassword.setReadable(true, true)
        temporaryPassword.setWritable(true, true)
        try {
            val result = runToolInternal(
                "initdb",
                listOf("-D", dataDir.absolutePath, "-U", USERNAME, "--no-locale", "--encoding=UTF8",
                    "--auth-local=scram-sha-256", "--auth-host=scram-sha-256",
                    "--pwfile=${temporaryPassword.absolutePath}",
                    "-c", "dynamic_library_path=${moduleLibDir.absolutePath}"),
                INITDB_TIMEOUT_MS,
            )
            check(result.exitCode == 0) { "initdb failed: ${result.output.take(MAX_ERROR_CHARS)}" }
        } finally {
            temporaryPassword.delete()
        }
        check(File(dataDir, "PG_VERSION").isFile) { "initdb did not create a PostgreSQL cluster." }
        File(dataDir, "postgresql.auto.conf").appendText(
            "\nlisten_addresses = '$LOOPBACK'\nport = $currentPort\nunix_socket_directories = ''\n" +
                "dynamic_library_path = '${moduleLibDir.absolutePath}'\n",
        )
    }

    private fun ensurePayload() {
        if (File(payloadDir, ".ready").isFile) return
        val staging = File(dataRoot, ".payload-${BuildConfig.POSTGRESQL_VERSION}-${AndroidProcess.myPid()}")
        staging.deleteRecursively()
        check(staging.mkdirs()) { "Unable to create PostgreSQL payload staging directory." }
        var total = 0L
        try {
            ZipInputStream(service.assets.open(BuildConfig.POSTGRESQL_ASSET)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val relative = File(entry.name)
                    check(!relative.isAbsolute && relative.toPath().none { it.toString() == ".." }) {
                        "Unsafe path in PostgreSQL support archive."
                    }
                    val destination = File(staging, entry.name).canonicalFile
                    check(destination.toPath().startsWith(staging.canonicalFile.toPath())) {
                        "PostgreSQL support path escapes its private directory."
                    }
                    if (entry.isDirectory) destination.mkdirs() else {
                        destination.parentFile?.mkdirs()
                        FileOutputStream(destination).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= MAX_UNPACKED_BYTES) { "PostgreSQL support archive exceeds its size limit." }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            check(File(staging, "share/postgres.bki").isFile) {
                "PostgreSQL support archive is missing system catalog definitions."
            }
            File(staging, ".ready").writeText(BuildConfig.POSTGRESQL_VERSION)
            payloadDir.deleteRecursively()
            check(staging.renameTo(payloadDir)) { "Unable to install the PostgreSQL support files." }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun serverIsRunning(): Boolean {
        if (server?.isRunning() == true) return true
        if (!File(dataDir, "PG_VERSION").isFile) return false
        return runToolInternal("pg_ctl", listOf("-D", dataDir.absolutePath, "status"), 5_000).exitCode == 0
    }

    private fun ChildProcess.isRunning(): Boolean = try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun runToolInternal(
        name: String,
        args: List<String>,
        timeoutMs: Long,
        stdinText: String? = null,
    ): CommandResult {
        val process = ProcessBuilder(listOf(executable(name)) + args)
            .directory(dataRoot)
            .redirectErrorStream(true)
            .apply {
                environment().apply {
                    put("LINKORA_PGSHAREDIR", shareDir.absolutePath)
                    put("LINKORA_PGLIBDIR", moduleLibDir.absolutePath)
                    put("LINKORA_POSTGRES_EXEC", executable("postgres"))
                    put("LD_LIBRARY_PATH", moduleLibDir.absolutePath)
                    put("PGDATA", dataDir.absolutePath)
                    put("PGPORT", currentPort.toString())
                    put("PGHOST", LOOPBACK)
                    put("PGUSER", USERNAME)
                    put("PGDATABASE", DATABASE)
                    if (passwordFile.isFile) put("PGPASSWORD", passwordFile.readText())
                    put("HOME", service.filesDir.absolutePath)
                    put("LANG", "C")
                }
            }
            .start()
        val output = ByteArrayOutputStream()
        var overLimit = false
        val reader = Thread({
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        synchronized(output) {
                            val remaining = MAX_COMMAND_OUTPUT_BYTES - output.size()
                            if (remaining > 0) output.write(buffer, 0, minOf(count, remaining))
                            if (count > remaining) overLimit = true
                        }
                        if (overLimit) {
                            process.destroy()
                            break
                        }
                    }
                }
            } catch (_: IOException) {
                // Pipe closed when the child process stopped or was terminated.
            }
        }, "postgresql-command-output").apply { isDaemon = true; start() }
        try {
            process.outputStream.use { stdin ->
                if (stdinText != null) {
                    stdin.write(stdinText.toByteArray(Charsets.UTF_8))
                    stdin.flush()
                }
            }
        } catch (_: IOException) {
            // Child process exited before reading stdin.
        }
        if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            throw IllegalStateException("PostgreSQL $name exceeded its time limit.")
        }
        reader.join(2_000)
        val captured = synchronized(output) { output.toString(Charsets.UTF_8.name()) }
        check(!overLimit) { "PostgreSQL $name output exceeded the 1 MiB limit." }
        return CommandResult(process.exitValue(), captured)
    }

    private fun collectServerOutput(input: InputStream): Thread = Thread({
        val previous = File(dataRoot, "postgres.log.1")
        if (logFile.length() > MAX_LOG_BYTES) {
            previous.delete()
            logFile.renameTo(previous)
        }
        try {
            input.use { stream ->
                FileOutputStream(logFile, true).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (logFile.length() < MAX_LOG_BYTES) {
                            output.write(buffer, 0, minOf(count, (MAX_LOG_BYTES - logFile.length()).toInt()))
                            output.flush()
                        }
                    }
                }
            }
        } catch (_: IOException) {
            // Pipe closed when PostgreSQL stopped.
        }
    }, "postgresql-server-log").apply { isDaemon = true; start() }

    private fun rotateLog() {
        if (logFile.length() <= MAX_LOG_BYTES) return
        val previous = File(dataRoot, "postgres.log.1")
        previous.delete()
        logFile.renameTo(previous)
    }

    private fun tailLog(): String = logFile.takeIf(File::isFile)?.readText()
        ?.takeLast(MAX_ERROR_CHARS).orEmpty()

    private fun readPid(): String = File(dataDir, "postmaster.pid").takeIf(File::isFile)
        ?.useLines { it.firstOrNull().orEmpty() }.orEmpty()

    private fun executable(name: String): String {
        require(name in NATIVE_EXECUTABLES) { "Unknown PostgreSQL executable." }
        val file = File(libraryDir, "lib$name.so")
        check(file.canExecute()) { "PostgreSQL executable is missing from the installed APK: $name" }
        return file.absolutePath
    }

    private fun validatePassword(password: String): String {
        require(password.length in 16..256 && password.none { it == '\n' || it == '\r' || it == '\u0000' }) {
            "PostgreSQL password must be 16 to 256 characters without line breaks."
        }
        return password
    }

    private fun generatePassword(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    private data class CommandResult(val exitCode: Int, val output: String)

    private companion object {
        const val USERNAME = "linkora"
        const val DATABASE = "postgres"
        const val LOOPBACK = "127.0.0.1"
        const val DEFAULT_PORT = 5432
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        const val INITDB_TIMEOUT_MS = 180_000L
        const val SQL_TIMEOUT_MS = 30_000L
        const val TOOL_TIMEOUT_MS = 120_000L
        const val SHUTDOWN_TIMEOUT_SECONDS = 25L
        const val MAX_COMMAND_OUTPUT_BYTES = 1024 * 1024
        const val MAX_RESULT_CHARS = 28 * 1024
        const val MAX_ERROR_CHARS = 8 * 1024
        const val MAX_LOG_BYTES = 2L * 1024 * 1024
        const val MAX_UNPACKED_BYTES = 128L * 1024 * 1024
        val ALLOWED_TOOLS = setOf(
            "createdb", "dropdb", "createuser", "dropuser", "pg_dump", "pg_dumpall",
            "pg_restore", "pg_basebackup", "pg_checksums", "pg_controldata", "pg_isready",
            "pg_verifybackup", "pg_waldump", "psql", "reindexdb", "vacuumdb", "pgbench",
        )
        val NATIVE_EXECUTABLES = setOf(
            "clusterdb", "createdb", "createuser", "dropdb", "dropuser", "ecpg", "initdb",
            "oid2name", "pg_amcheck", "pg_archivecleanup", "pg_basebackup", "pg_checksums",
            "pg_combinebackup", "pg_config", "pg_controldata", "pg_createsubscriber", "pg_ctl",
            "pg_dump", "pg_dumpall", "pg_isready", "pg_receivewal", "pg_recvlogical", "pg_resetwal",
            "pg_restore", "pg_rewind", "pg_test_fsync", "pg_test_timing", "pg_upgrade", "pg_verifybackup",
            "pg_waldump", "pg_walsummary", "pgbench", "postgres", "psql", "reindexdb", "vacuumdb", "vacuumlo",
        )
    }
}

private fun Map<String, String>.required(key: String): String =
    this[key] ?: throw IllegalArgumentException("Missing PostgreSQL request field: $key")
