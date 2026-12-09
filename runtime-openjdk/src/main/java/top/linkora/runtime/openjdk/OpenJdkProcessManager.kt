package top.linkora.runtime.openjdk

import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

internal class OpenJdkProcessManager(private val service: OpenJdkRuntimeService) {
    private val root = File(service.filesDir, "openjdk-runtime")
    private val image = File(root, "jre-${BuildConfig.OPENJDK_VERSION}")
    private val jarsDir = File(root, "jars")
    private val homeDir = File(root, "home")
    private val tempDir = File(root, "tmp")
    private val logFile = File(root, "java-output.log")
    private val lastJarFile = File(root, "last-jar-id")
    private var child: Process? = null
    private var activeJarId: String? = null
    private var finalExitCode: Int? = null
    private var payloadReady = false
    private var lastError: String? = null
    private var logTruncated = false

    @Synchronized
    fun importAndStart(uri: Uri): Map<String, String> {
        val displayName = displayName(uri)
        val id = UUID.randomUUID().toString()
        val destination = jarFile(id)
        root.mkdirs()
        jarsDir.mkdirs()
        val storedBytes = jarsDir.listFiles { file -> file.isFile && file.extension == "jar" }
            .orEmpty().sumOf(File::length)
        require(storedBytes < MAX_TOTAL_JAR_BYTES) { "Private JAR storage is full (512 MiB limit)." }
        val importLimit = minOf(MAX_JAR_BYTES, MAX_TOTAL_JAR_BYTES - storedBytes)
        val partial = File(jarsDir, "$id.jar.partial")
        var size = 0L
        try {
            val input = requireNotNull(service.contentResolver.openInputStream(uri)) {
                "The selected JAR could not be opened."
            }
            input.use { source ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= importLimit) { "JAR exceeds the per-file or 512 MiB total storage limit." }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(size > 0) { "The selected JAR is empty." }
            check(partial.renameTo(destination)) { "Could not finish importing the selected JAR." }
        } finally {
            partial.delete()
        }
        File(jarsDir, "$id.name").writeText(displayName)
        lastJarFile.writeText(id)
        return startStoredJar(id, emptyList())
    }

    @Synchronized
    fun startStoredJar(id: String, arguments: List<String>): Map<String, String> {
        require(id.matches(JAR_ID)) { "Invalid stored JAR identifier." }
        require(arguments.size <= MAX_ARGUMENTS) { "Too many JAR arguments." }
        require(arguments.all { it.length <= MAX_ARGUMENT_LENGTH && '\u0000' !in it }) {
            "A JAR argument exceeds the supported length."
        }
        val jar = jarFile(id)
        check(jar.isFile) { "Stored JAR not found. Import it again before running." }
        lastJarFile.writeText(id)
        child?.takeIf(Process::isAlive)?.let { error("A Java process is already running.") }
        ensureRuntimeImage()
        verifyJavaLauncher()

        root.mkdirs()
        homeDir.mkdirs()
        tempDir.mkdirs()
        logFile.parentFile?.mkdirs()
        if (logFile.length() > MAX_LOG_BYTES) logFile.writeText("")
        val command = buildList {
            add(javaLauncher.absolutePath)
            add("-Xms16m")
            add("-Xmx${MAX_HEAP_MIB}m")
            add("-Djava.home=${image.absolutePath}")
            add("-Duser.home=${homeDir.absolutePath}")
            add("-Djava.io.tmpdir=${tempDir.absolutePath}")
            add("-Djava.library.path=${File(image, "lib/server").absolutePath}:${File(image, "lib").absolutePath}")
            add("-jar")
            add(jar.absolutePath)
            addAll(arguments)
        }
        val process = ProcessBuilder(command)
            .directory(jar.parentFile)
            .redirectErrorStream(true)
            .apply {
                environment()["JAVA_HOME"] = image.absolutePath
                environment()["HOME"] = homeDir.absolutePath
                environment()["TMPDIR"] = tempDir.absolutePath
                environment()["LD_LIBRARY_PATH"] = listOf(
                    File(image, "lib/server").absolutePath,
                    File(image, "lib").absolutePath,
                    service.applicationInfo.nativeLibraryDir,
                ).joinToString(":")
            }
            .start()
        child = process
        activeJarId = id
        finalExitCode = null
        lastError = null
        if (logFile.length() > MAX_LOG_BYTES) logFile.writeText("")
        logTruncated = false
        Thread({ captureOutput(process) }, "openjdk-output-capture").apply { isDaemon = true; start() }
        Thread({
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            synchronized(this) {
                if (child === process) {
                    child = null
                    finalExitCode = exitCode
                }
            }
        }, "openjdk-child-monitor").apply { isDaemon = true; start() }
        return mapOf(
            "status" to "running",
            "jarId" to id,
            "jarName" to jarName(id),
            "heapLimitMiB" to MAX_HEAP_MIB.toString(),
        )
    }

    @Synchronized
    fun lastStoredJarId(): String {
        val id = lastJarFile.takeIf { it.isFile }?.readText()?.trim().orEmpty()
        require(id.matches(JAR_ID) && jarFile(id).isFile) { "No imported JAR is available to run." }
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
        val id = activeJarId.orEmpty()
        return mapOf(
            "status" to if (running) "running" else "stopped",
            "runtimeVersion" to BuildConfig.OPENJDK_VERSION,
            "jarId" to id,
            "jarName" to id.takeIf(String::isNotEmpty)?.let(::jarName).orEmpty(),
            "heapLimitMiB" to MAX_HEAP_MIB.toString(),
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
    fun listJars(): Map<String, String> {
        jarsDir.mkdirs()
        val jars = jarsDir.listFiles { file -> file.isFile && file.extension == "jar" }.orEmpty()
        val records = jars.sortedByDescending(File::lastModified).take(MAX_LISTED_JARS).joinToString("\n") { jar ->
            "${jar.nameWithoutExtension}\t${jarName(jar.nameWithoutExtension)}\t${jar.length()}"
        }
        return mapOf("status" to "ok", "jars" to records)
    }

    private fun ensureRuntimeImage() {
        if (payloadReady) return
        val launcher = javaLauncher
        check(launcher.isFile && launcher.canExecute()) { "The packaged Android Java launcher is unavailable." }
        val expectedLauncher = BuildConfig.OPENJDK_LAUNCHER_SHA256
        val expectedAsset = BuildConfig.OPENJDK_ASSET_SHA256
        check(expectedLauncher.matches(SHA256) && sha256(launcher) == expectedLauncher) {
            "The packaged OpenJDK launcher failed its integrity check."
        }
        check(expectedAsset.matches(SHA256)) { "The packaged OpenJDK runtime image has no integrity pin." }

        val asset = BuildConfig.OPENJDK_RUNTIME_ASSET
        val stamp = File(image, ".linkora-runtime-image")
        if (stamp.isFile && stamp.readText() == expectedAsset && File(image, "lib/modules").isFile) {
            payloadReady = true
            return
        }
        image.deleteRecursively()
        val staging = File(root, "jre-extract-${UUID.randomUUID()}")
        check(staging.mkdirs()) { "Could not create private OpenJDK staging storage." }
        var expandedBytes = 0L
        var entryCount = 0
        try {
            service.assets.open(asset).use { raw ->
                check(sha256(raw) == expectedAsset) { "OpenJDK runtime asset failed its integrity check." }
            }
            service.assets.open(asset).use { raw -> ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    check(entryCount <= MAX_RUNTIME_IMAGE_ENTRIES) { "OpenJDK runtime image has too many archive entries." }
                    val rawPath = entry.name.replace('\\', '/')
                    val relative = if (entry.isDirectory) rawPath.trimEnd('/') else rawPath
                    require(relative.isNotEmpty() && !relative.startsWith('/') && relative.split('/').none { it == ".." || it.isEmpty() }) {
                        "Unsafe path found in OpenJDK runtime asset."
                    }
                    val output = File(staging, relative)
                    val canonicalRoot = staging.canonicalPath + File.separator
                    check(output.canonicalPath.startsWith(canonicalRoot)) { "OpenJDK image entry escaped its private directory." }
                    if (entry.isDirectory) {
                        check(output.mkdirs() || output.isDirectory) { "Could not create OpenJDK image directory." }
                    } else {
                        output.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
                        FileOutputStream(output).use { stream ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                expandedBytes += count
                                check(expandedBytes <= MAX_RUNTIME_IMAGE_BYTES) { "OpenJDK image exceeds the extraction size limit." }
                                stream.write(buffer, 0, count)
                            }
                        }
                        output.setReadable(true, false)
                    }
                    zip.closeEntry()
                }
            } }
            val release = File(staging, "release")
            check(release.isFile && release.readText().contains("JAVA_VERSION=\"${BuildConfig.OPENJDK_VERSION}\"")) {
                "Extracted OpenJDK image version does not match the runtime descriptor."
            }
            check(File(staging, "lib/modules").isFile) { "OpenJDK runtime image is missing its module archive." }
            stampFor(staging).writeText(expectedAsset)
            check(staging.renameTo(image)) { "Could not atomically install the private OpenJDK image." }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
        payloadReady = true
    }

    private fun verifyJavaLauncher() {
        val probeLog = File(root, "java-version.log")
        probeLog.writeText("")
        val probe = ProcessBuilder(javaLauncher.absolutePath, "-version")
            .redirectErrorStream(true)
            .redirectOutput(probeLog)
            .apply {
                environment()["JAVA_HOME"] = image.absolutePath
                environment()["LD_LIBRARY_PATH"] = listOf(
                    File(image, "lib/server").absolutePath,
                    File(image, "lib").absolutePath,
                    service.applicationInfo.nativeLibraryDir,
                ).joinToString(":")
            }
            .start()
        if (!probe.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            probe.destroyForcibly()
            error("Java 17 did not complete its version probe within the startup limit.")
        }
        val output = probeLog.readText().take(2_048)
        check(probe.exitValue() == 0 && "17.0" in output && BuildConfig.OPENJDK_VERSION in File(image, "release").readText()) {
            "The packaged Java launcher did not start correctly: ${output.take(512)}"
        }
    }

    private fun displayName(uri: Uri): String {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.take(128) ?: "application.jar"
        service.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) name = cursor.getString(column)?.take(128) ?: name
            }
        }
        return name.replace(Regex("[\\r\\n\\t]"), " ").ifBlank { "application.jar" }
    }

    private fun jarFile(id: String): File {
        require(id.matches(JAR_ID)) { "Invalid stored JAR identifier." }
        val file = File(jarsDir, "$id.jar")
        check(file.canonicalFile.parentFile == jarsDir.canonicalFile) { "JAR path is outside private storage." }
        return file
    }

    private fun jarName(id: String): String = File(jarsDir, "$id.name")
        .takeIf { it.isFile }?.readText()?.take(128)?.ifBlank { "$id.jar" } ?: "$id.jar"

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
        runCatching {
            process.inputStream.use { input ->
                FileOutputStream(logFile, true).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    try {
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
                    } catch (_: java.io.IOException) {
                        // Android closes process pipes when stop() destroys the child, interrupting read().
                    } finally {
                        runCatching { output.fd.sync() }
                    }
                }
            }
        }
    }

    private fun sha256(file: File): String = file.inputStream().use(::sha256)

    private fun sha256(input: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun stampFor(directory: File) = File(directory, ".linkora-runtime-image")

    private val javaLauncher: File
        get() = File(service.applicationInfo.nativeLibraryDir, "libjava_runtime.so")

    private companion object {
        val JAR_ID = Regex("[a-f0-9-]{36}")
        val SHA256 = Regex("[a-f0-9]{64}")
        const val MAX_JAR_BYTES = 128L * 1024 * 1024
        const val MAX_TOTAL_JAR_BYTES = 512L * 1024 * 1024
        const val MAX_RUNTIME_IMAGE_BYTES = 1_500L * 1024 * 1024
        const val MAX_RUNTIME_IMAGE_ENTRIES = 100_000
        const val MAX_LOG_BYTES = 1L * 1024 * 1024
        const val MAX_LOG_TAIL_BYTES = 24 * 1024
        const val MAX_LISTED_JARS = 100
        const val MAX_ARGUMENTS = 32
        const val MAX_ARGUMENT_LENGTH = 1_024
        const val MAX_HEAP_MIB = 512
        const val PROBE_TIMEOUT_SECONDS = 30L
        const val STOP_TIMEOUT_SECONDS = 3L
    }
}
