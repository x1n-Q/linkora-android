package top.linkora.runtime.python

import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

internal class PythonProcessManager(private val service: PythonRuntimeService) {
    private val root = File(service.filesDir, "python-runtime")
    private val pythonHome = File(root, "python-home-${BuildConfig.PYTHON_VERSION}")
    private val scriptsDir = File(root, "scripts")
    private val homeDir = File(root, "home")
    private val tempDir = File(root, "tmp")
    private val logFile = File(root, "python-output.log")
    private val lastScriptFile = File(root, "last-script-id")
    private var child: Process? = null
    private var activeScriptId: String? = null
    private var finalExitCode: Int? = null
    private var payloadReady = false
    private var lastError: String? = null
    private var logTruncated = false

    @Synchronized
    fun importAndStart(uri: Uri): Map<String, String> {
        val displayName = displayName(uri)
        val id = UUID.randomUUID().toString()
        val destination = scriptFile(id)
        root.mkdirs()
        scriptsDir.mkdirs()
        val storedBytes = scriptsDir.listFiles { file -> file.isFile && file.extension == "py" }
            .orEmpty().sumOf(File::length)
        require(storedBytes < MAX_TOTAL_SCRIPT_BYTES) {
            "Private Python script storage is full (64 MiB limit)."
        }
        val importLimit = minOf(MAX_SCRIPT_BYTES, MAX_TOTAL_SCRIPT_BYTES - storedBytes)
        val partial = File(scriptsDir, "$id.py.partial")
        var size = 0L
        try {
            val input = requireNotNull(service.contentResolver.openInputStream(uri)) {
                "The selected Python script could not be opened."
            }
            input.use { source ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= importLimit) {
                            "Python script exceeds the per-file (8 MiB) or total (64 MiB) storage limit."
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(size > 0) { "The selected Python script is empty." }
            check(partial.renameTo(destination)) { "Could not finish importing the selected Python script." }
        } finally {
            partial.delete()
        }
        File(scriptsDir, "$id.name").writeText(displayName)
        lastScriptFile.writeText(id)
        return startStoredScript(id, emptyList())
    }

    @Synchronized
    fun startStoredScript(id: String, arguments: List<String>): Map<String, String> {
        require(id.matches(SCRIPT_ID)) { "Invalid stored script identifier." }
        require(arguments.size <= MAX_ARGUMENTS) { "Too many script arguments." }
        require(arguments.all { it.length <= MAX_ARGUMENT_LENGTH && '\u0000' !in it }) {
            "A script argument exceeds the supported length."
        }
        val script = scriptFile(id)
        check(script.isFile) { "Stored Python script not found. Import it again before running." }
        lastScriptFile.writeText(id)
        child?.takeIf(Process::isAlive)?.let { error("A Python process is already running.") }
        ensureRuntimeHome()
        verifyPythonLauncher()

        root.mkdirs()
        homeDir.mkdirs()
        tempDir.mkdirs()
        logFile.parentFile?.mkdirs()
        if (logFile.length() > MAX_LOG_BYTES) logFile.writeText("")
        val command = buildList {
            add(pythonLauncher.absolutePath)
            add("-u")
            add(script.absolutePath)
            addAll(arguments)
        }
        val process = ProcessBuilder(command)
            .directory(scriptsDir)
            .redirectErrorStream(true)
            .apply { configureEnvironment(environment()) }
            .start()
        child = process
        activeScriptId = id
        finalExitCode = null
        lastError = null
        if (logFile.length() > MAX_LOG_BYTES) logFile.writeText("")
        logTruncated = false
        Thread({ captureOutput(process) }, "python-output-capture").apply { isDaemon = true; start() }
        Thread({
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            synchronized(this) {
                if (child === process) {
                    child = null
                    finalExitCode = exitCode
                }
            }
        }, "python-child-monitor").apply { isDaemon = true; start() }
        return mapOf(
            "status" to "running",
            "scriptId" to id,
            "scriptName" to scriptName(id),
            "runtimeVersion" to BuildConfig.PYTHON_VERSION,
        )
    }

    @Synchronized
    fun lastStoredScriptId(): String {
        val id = lastScriptFile.takeIf { it.isFile }?.readText()?.trim().orEmpty()
        require(id.matches(SCRIPT_ID) && scriptFile(id).isFile) {
            "No imported Python script is available to run."
        }
        return id
    }

    @Synchronized
    fun stop(): Map<String, String> {
        val process = child
        if (process == null || !process.isAlive) {
            child = null
            return status() + mapOf("stopped" to "true")
        }
        process.destroy()
        if (!process.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        val exitCode = runCatching { process.exitValue() }.getOrNull()
        if (child === process) child = null
        finalExitCode = exitCode
        return status() + mapOf("stopped" to "true")
    }

    @Synchronized
    fun status(): Map<String, String> {
        val running = child?.isAlive == true
        val id = activeScriptId.orEmpty()
        return mapOf(
            "status" to if (running) "running" else "stopped",
            "runtimeVersion" to BuildConfig.PYTHON_VERSION,
            "scriptId" to id,
            "scriptName" to id.takeIf(String::isNotEmpty)?.let(::scriptName).orEmpty(),
            "exitCode" to finalExitCode?.toString().orEmpty(),
            "message" to lastError.orEmpty(),
        )
    }

    @Synchronized
    fun reportFailure(message: String) {
        lastError = message.take(512)
    }

    @Synchronized
    fun logs(): Map<String, String> = mapOf(
        "status" to "ok",
        "output" to readLogTail(),
        "truncated" to (logTruncated || logFile.length() > MAX_LOG_TAIL_BYTES).toString(),
    )

    @Synchronized
    fun listScripts(): Map<String, String> {
        scriptsDir.mkdirs()
        val scripts = scriptsDir.listFiles { file -> file.isFile && file.extension == "py" }.orEmpty()
        val records = scripts.sortedByDescending(File::lastModified).take(MAX_LISTED_SCRIPTS).joinToString("\n") { file ->
            "${file.nameWithoutExtension}\t${scriptName(file.nameWithoutExtension)}\t${file.length()}"
        }
        return mapOf("status" to "ok", "scripts" to records)
    }

    private fun ensureRuntimeHome() {
        if (payloadReady) return
        val launcher = pythonLauncher
        check(launcher.isFile && launcher.canExecute()) {
            "The packaged Android Python launcher is unavailable."
        }
        val expectedLauncher = BuildConfig.PYTHON_LAUNCHER_SHA256
        val expectedAsset = BuildConfig.PYTHON_ASSET_SHA256
        check(expectedLauncher.matches(SHA256) && sha256(launcher) == expectedLauncher) {
            "The packaged Python launcher failed its integrity check."
        }
        check(expectedAsset.matches(SHA256)) {
            "The packaged Python standard library archive has no integrity pin."
        }

        val asset = BuildConfig.PYTHON_RUNTIME_ASSET
        val majorMinor = pythonSeries()
        val sentinel = File(pythonHome, "lib/python$majorMinor/encodings/__init__.py")
        val stamp = stampFor(pythonHome)
        if (stamp.isFile && stamp.readText() == expectedAsset && sentinel.isFile) {
            payloadReady = true
            return
        }
        pythonHome.deleteRecursively()
        val staging = File(root, "python-extract-${UUID.randomUUID()}")
        val libraryRoot = File(staging, "lib")
        check(libraryRoot.mkdirs()) { "Could not create private Python runtime storage." }
        var expandedBytes = 0L
        var entryCount = 0
        try {
            service.assets.open(asset).use { raw ->
                check(sha256(raw) == expectedAsset) {
                    "Python standard library archive failed its integrity check."
                }
            }
            service.assets.open(asset).use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        entryCount++
                        check(entryCount <= MAX_RUNTIME_ASSET_ENTRIES) {
                            "Python standard library archive has too many entries."
                        }
                        val rawPath = entry.name.replace('\\', '/')
                        val relative = if (entry.isDirectory) rawPath.trimEnd('/') else rawPath
                        require(
                            relative.isNotEmpty() &&
                                !relative.startsWith('/') &&
                                relative.split('/').none { it == ".." || it == "." || it.isEmpty() },
                        ) {
                            "Unsafe path found in Python standard library archive."
                        }
                        val output = File(libraryRoot, relative)
                        val canonicalRoot = libraryRoot.canonicalPath + File.separator
                        check(output.canonicalPath.startsWith(canonicalRoot)) {
                            "Python standard library entry escaped its private directory."
                        }
                        if (entry.isDirectory) {
                            check(output.mkdirs() || output.isDirectory) {
                                "Could not create Python standard library directory."
                            }
                        } else {
                            output.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
                            FileOutputStream(output).use { stream ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    expandedBytes += count
                                    check(expandedBytes <= MAX_RUNTIME_ASSET_BYTES) {
                                        "Python standard library exceeds the extraction size limit."
                                    }
                                    stream.write(buffer, 0, count)
                                }
                            }
                            output.setReadable(true, false)
                        }
                        zip.closeEntry()
                    }
                }
            }
            check(File(libraryRoot, "python$majorMinor/encodings/__init__.py").isFile) {
                "Extracted Python standard library is incomplete."
            }
            stampFor(staging).writeText(expectedAsset)
            check(staging.renameTo(pythonHome)) {
                "Could not atomically install the private Python runtime home."
            }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
        payloadReady = true
    }

    private fun verifyPythonLauncher() {
        val probeLog = File(root, "python-version.log")
        probeLog.writeText("")
        val probe = ProcessBuilder(pythonLauncher.absolutePath, "-V")
            .redirectErrorStream(true)
            .redirectOutput(probeLog)
            .apply { configureEnvironment(environment()) }
            .start()
        if (!probe.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            probe.destroyForcibly()
            error("Python did not complete its version probe within the startup limit.")
        }
        val output = probeLog.readText().take(2_048)
        check(probe.exitValue() == 0 && "Python ${BuildConfig.PYTHON_VERSION}" in output) {
            "The packaged Python launcher did not start correctly: ${output.take(512)}"
        }
    }

    private fun configureEnvironment(environment: MutableMap<String, String>) {
        val nativeDir = service.applicationInfo.nativeLibraryDir
        val existingLibraryPath = environment["LD_LIBRARY_PATH"].orEmpty()
        environment["LD_LIBRARY_PATH"] = listOf(nativeDir, existingLibraryPath)
            .filter(String::isNotBlank)
            .joinToString(File.pathSeparator)
        environment["PYTHONHOME"] = pythonHome.absolutePath
        environment["PYTHONPATH"] = nativeDir
        environment["PYTHONNOUSERSITE"] = "1"
        environment["PYTHONDONTWRITEBYTECODE"] = "1"
        environment["OPENSSL_MODULES"] = File(pythonHome, "lib/ossl-modules").absolutePath
        environment["HOME"] = homeDir.absolutePath
        environment["TMPDIR"] = tempDir.absolutePath
    }

    private fun pythonSeries(): String =
        BuildConfig.PYTHON_VERSION.split('.').take(2).joinToString(".")

    private fun displayName(uri: Uri): String {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.take(128) ?: "script.py"
        service.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) name = cursor.getString(column)?.take(128) ?: name
            }
        }
        return name.replace(Regex("[\\r\\n\\t]"), " ").ifBlank { "script.py" }
    }

    private fun scriptFile(id: String): File {
        require(id.matches(SCRIPT_ID)) { "Invalid stored script identifier." }
        val file = File(scriptsDir, "$id.py")
        check(file.canonicalFile.parentFile == scriptsDir.canonicalFile) {
            "Python script path is outside private storage."
        }
        return file
    }

    private fun scriptName(id: String): String = File(scriptsDir, "$id.name")
        .takeIf { it.isFile }?.readText()?.take(128)?.ifBlank { "$id.py" } ?: "$id.py"

    private fun readLogTail(): String {
        if (!logFile.isFile) return ""
        RandomAccessFile(logFile, "r").use { file ->
            val start = (file.length() - MAX_LOG_TAIL_BYTES).coerceAtLeast(0)
            file.seek(start)
            val bytes = ByteArray((file.length() - start).toInt())
            file.readFully(bytes)
            return String(bytes, Charsets.UTF_8).takeLast(MAX_LOG_TAIL_BYTES)
        }
    }

    private fun captureOutput(process: Process) {
        process.inputStream.use { input ->
            FileOutputStream(logFile, true).use { output ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    synchronized(this) {
                        val available = (MAX_LOG_BYTES - logFile.length()).coerceAtLeast(0).toInt()
                        val writeCount = minOf(count, available)
                        if (writeCount > 0) output.write(buffer, 0, writeCount)
                        if (writeCount < count) logTruncated = true
                    }
                }
                output.fd.sync()
            }
        }
    }

    private fun sha256(file: File): String = file.inputStream().use(::sha256)

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun stampFor(directory: File) = File(directory, ".linkora-runtime-home")

    private val pythonLauncher: File
        get() = File(service.applicationInfo.nativeLibraryDir, "libpython_runtime.so")

    private companion object {
        val SCRIPT_ID = Regex("[a-f0-9-]{36}")
        val SHA256 = Regex("[a-f0-9]{64}")
        const val MAX_SCRIPT_BYTES = 8L * 1024 * 1024
        const val MAX_TOTAL_SCRIPT_BYTES = 64L * 1024 * 1024
        const val MAX_RUNTIME_ASSET_BYTES = 256L * 1024 * 1024
        const val MAX_RUNTIME_ASSET_ENTRIES = 50_000
        const val MAX_LOG_BYTES = 1L * 1024 * 1024
        const val MAX_LOG_TAIL_BYTES = 24 * 1024
        const val MAX_LISTED_SCRIPTS = 100
        const val MAX_ARGUMENTS = 32
        const val MAX_ARGUMENT_LENGTH = 1_024
        const val PROBE_TIMEOUT_SECONDS = 30L
        const val STOP_TIMEOUT_SECONDS = 3L
    }
}
