package top.linkora.mobile.pccontrol

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import top.linkora.pccontrol.contract.transport.PcControlRuntime
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Discovers installed independent v2 runtime modules (such as PostgreSQL,
 * OpenJDK, and Python) via `top.linkora.runtime.v2.BIND` and bridges bounded,
 * allow-listed status, upload, and control actions for Server Management.
 *
 * Uninstalled v2 runtimes are never synthesized and remain completely hidden.
 */
class PcControlV2RuntimeBridge(context: Context) {
    private val appContext = context.applicationContext
    private val projectsRoot = File(appContext.filesDir, "panel-v2-projects")
    private val activeUploads = ConcurrentHashMap<String, UploadSession>()
    private val pinnedConnections = ConcurrentHashMap<String, ServiceConnection>()

    data class DiscoveredV2Runtime(
        val id: String,
        val name: String,
        val packageName: String,
        val serviceClassName: String,
        val version: String,
        val summary: String,
        val capabilities: List<String>,
    ) {
        val isPostgres: Boolean get() = "database.postgresql" in capabilities
        val isPython: Boolean get() = "python.script.execution" in capabilities
        val isOpenJdk: Boolean get() = "java.jar.execution" in capabilities
        val isRunnableProject: Boolean get() = isPython || isOpenJdk
    }

    data class ActionResult(
        val statusCode: Int,
        val jsonBody: String,
        val auditSubject: String,
        val ok: Boolean,
    )

    private data class UploadSession(
        val uploadId: String,
        val packageName: String,
        val fileName: String,
        val stagingFile: File,
        val maxBytes: Long,
        var writtenBytes: Long = 0L,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    private data class UploadedArtifactMeta(
        val fileName: String,
        val sizeBytes: Long,
        val file: File,
    )

    @Suppress("DEPRECATION")
    fun discoverInstalled(): List<DiscoveredV2Runtime> {
        val pm = appContext.packageManager
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
        val flags = PackageManager.GET_META_DATA.toLong()
        val services = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags))
            } else {
                pm.queryIntentServices(intent, flags.toInt())
            }
        }.getOrDefault(emptyList())

        return services.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            val requiredPermission = service.permission?.takeIf(String::isNotBlank)
            if (requiredPermission != null &&
                appContext.checkSelfPermission(requiredPermission) != PackageManager.PERMISSION_GRANTED
            ) {
                return@mapNotNull null
            }
            val meta = service.metaData ?: return@mapNotNull null
            val id = meta.getString(LinkoraPlatformContract.META_ID)?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val name = meta.getString(LinkoraPlatformContract.META_NAME)?.takeIf(String::isNotBlank) ?: id
            val version = meta.get(LinkoraPlatformContract.META_VERSION)?.toString()?.trim().orEmpty()
            val summary = meta.getString(LinkoraPlatformContract.META_SUMMARY).orEmpty()
            val capabilities = meta.getString(LinkoraPlatformContract.META_PROVIDES)
                .orEmpty()
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
            DiscoveredV2Runtime(
                id = id,
                name = name,
                packageName = service.packageName,
                serviceClassName = service.name,
                version = version,
                summary = summary,
                capabilities = capabilities,
            )
        }.distinctBy { it.packageName to it.id }.sortedBy { it.name.lowercase() }
    }

    fun discoverRuntimeStatuses(): List<PcControlRuntime> = discoverInstalled().map { provider ->
        val live = withBoundRuntime(provider, timeoutMs = 2_500L) { runtime ->
            runCatching { LinkoraModuleWire.decode(runtime.status("")) }.getOrNull()
        }
        val statusRaw = live?.get("status")?.lowercase().orEmpty()
        val running = statusRaw == "running"
        val phase = when (statusRaw) {
            "running" -> "Running"
            "starting" -> "Starting"
            "stopped", "idle", "" -> "Stopped"
            "error", "failed" -> "Error"
            else -> statusRaw.replaceFirstChar { it.uppercase() }
        }
        val port = live?.get("port")?.toIntOrNull()?.takeIf { running }
        val uploaded = readUploadedArtifact(provider.packageName)
        val detailMessage = buildString {
            val runtimeMsg = live?.get("message")?.takeIf(String::isNotBlank)
            val artifact = live?.get("jarName")?.takeIf(String::isNotBlank)
                ?: live?.get("scriptName")?.takeIf(String::isNotBlank)
                ?: uploaded?.fileName
            val exitCode = live?.get("exitCode")?.takeIf(String::isNotBlank)
            when {
                running && port != null -> append("Running locally on 127.0.0.1:$port.")
                running && artifact != null -> append("Running $artifact")
                runtimeMsg != null -> append(runtimeMsg)
                artifact != null && exitCode != null -> append("$phase · $artifact (exit $exitCode)")
                artifact != null -> append("$phase · $artifact")
                provider.summary.isNotBlank() -> append(provider.summary)
                else -> append("Installed v2 runtime.")
            }
        }
        PcControlRuntime(
            id = provider.id,
            displayName = provider.name.removeSuffix(" Runtime"),
            installState = "installed",
            version = provider.version.ifBlank {
                live?.get("version")?.takeIf(String::isNotBlank)
                    ?: live?.get("runtimeVersion")?.takeIf(String::isNotBlank)
            },
            packageName = provider.packageName,
            phase = phase,
            message = detailMessage,
            running = running,
            uptimeSeconds = null,
            memoryMb = null,
            port = port,
            capabilities = provider.capabilities,
            protocol = 2,
        )
    }

    fun handleAction(rawBody: String): ActionResult {
        val body = runCatching { JSONObject(rawBody) }.getOrElse {
            return errorResult(400, "panel_malformed", "v2 runtime request must be JSON.", "v2:malformed")
        }
        val packageName = body.optString("packageName").trim()
        val action = body.optString("action").trim()
        if (packageName.isEmpty() || action !in ALLOWED_ACTIONS) {
            return errorResult(400, "v2_invalid_request", "Unsupported v2 runtime action.", "v2:$action")
        }
        val provider = discoverInstalled().firstOrNull { it.packageName == packageName }
            ?: return errorResult(
                404,
                "v2_not_installed",
                "This runtime module is not installed on the phone.",
                "v2:missing:$packageName",
            )
        val subject = "v2:${provider.id}:$action"

        if (action == "tables" || action == "table" || action == "sql") {
            if (!provider.isPostgres) {
                return errorResult(400, "v2_unsupported_action", "SQL actions require a PostgreSQL runtime.", subject)
            }
        }
        if (action in UPLOAD_ACTIONS || action == "runUploaded" || action == "run") {
            if (!provider.isRunnableProject) {
                return errorResult(
                    400,
                    "v2_unsupported_action",
                    "Uploading and running project files is supported for Python and OpenJDK runtimes.",
                    subject,
                )
            }
        }

        return try {
            val responseJson = when (action) {
                "tables" -> handlePostgresTables(provider)
                "table" -> handlePostgresTablePreview(
                    provider = provider,
                    schema = body.optString("schema", "public").trim().ifEmpty { "public" },
                    table = body.optString("table").trim(),
                )
                "sql" -> {
                    val query = body.optString("query").trim()
                    if (query.isEmpty() || query.length > MAX_SQL_CHARS) {
                        return errorResult(400, "v2_invalid_sql", "SQL query must be 1 to $MAX_SQL_CHARS characters.", subject)
                    }
                    val fields = invokeRuntimeAction(provider, mapOf("action" to "sql", "query" to query))
                        ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                    buildActionPayload(provider, action, fields)
                }
                "uploadBegin" -> handleUploadBegin(provider, body)
                "uploadChunk" -> handleUploadChunk(provider, body)
                "uploadFinish" -> handleUploadFinish(provider, body)
                "runUploaded" -> handleRunUploaded(provider)
                "run" -> handleRunStoredArtifact(provider, body)
                "list" -> handleListArtifacts(provider)
                "start" -> {
                    if (provider.isPostgres) {
                        pinRuntimeConnection(provider)
                        ensurePostgresForegroundReady(provider)
                        val fields = invokeRuntimeAction(provider, mapOf("action" to "start"))
                            ?: run {
                                unpinRuntimeConnection(provider.packageName)
                                return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                            }
                        if (fields["status"] == "error" || fields["status"] == "failed") {
                            unpinRuntimeConnection(provider.packageName)
                        }
                        buildActionPayload(provider, action, fields)
                    } else if (provider.isRunnableProject) {
                        handleRunLastOrUploaded(provider)
                    } else {
                        val fields = invokeRuntimeAction(provider, mapOf("action" to "start"))
                            ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                        buildActionPayload(provider, action, fields)
                    }
                }
                "restart" -> {
                    if (provider.isPostgres) {
                        pinRuntimeConnection(provider)
                        ensurePostgresForegroundReady(provider)
                        val fields = invokeRuntimeAction(provider, mapOf("action" to "restart"))
                            ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                        buildActionPayload(provider, action, fields)
                    } else if (provider.isRunnableProject) {
                        stopIfRunning(provider)
                        handleRunLastOrUploaded(provider)
                    } else {
                        val fields = invokeRuntimeAction(provider, mapOf("action" to "restart"))
                            ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                        buildActionPayload(provider, action, fields)
                    }
                }
                "runLast" -> {
                    if (provider.isRunnableProject) {
                        handleRunLastOrUploaded(provider)
                    } else {
                        val fields = invokeRuntimeAction(provider, mapOf("action" to "runLast"))
                            ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                        buildActionPayload(provider, action, fields)
                    }
                }
                "stop" -> {
                    val fields = invokeRuntimeAction(provider, mapOf("action" to "stop"))
                        ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                    unpinRuntimeConnection(provider.packageName)
                    buildActionPayload(provider, action, fields)
                }
                "status" -> {
                    val fields = withBoundRuntime(provider) { runtime ->
                        LinkoraModuleWire.decode(runtime.status(""))
                    } ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                    buildActionPayload(provider, action, fields)
                }
                else -> {
                    val fields = invokeRuntimeAction(provider, mapOf("action" to action))
                        ?: return errorResult(503, "v2_unreachable", unreachableMessage(provider), subject)
                    buildActionPayload(provider, action, fields)
                }
            }
            val ok = responseJson.optBoolean("ok", true)
            ActionResult(
                statusCode = if (ok) 200 else 409,
                jsonBody = responseJson.toString(),
                auditSubject = subject,
                ok = ok,
            )
        } catch (error: PcControlServerBlockedException) {
            errorResult(409, "v2_background_blocked", error.message ?: BACKGROUND_BLOCKED, subject)
        } catch (error: IllegalArgumentException) {
            errorResult(400, "v2_invalid_request", error.message ?: "Invalid runtime request.", subject)
        } catch (error: SecurityException) {
            errorResult(403, "v2_unauthorized", "The runtime module rejected authorization from Linkora.", subject)
        } catch (error: Exception) {
            errorResult(500, "v2_failed", error.message ?: "v2 runtime request failed.", subject)
        }
    }

    private fun handleUploadBegin(provider: DiscoveredV2Runtime, body: JSONObject): JSONObject {
        pruneExpiredUploads()
        val rawName = body.optString("fileName").trim()
        val fileName = sanitizeArtifactName(rawName, provider)
        val expectedBytes = body.optLong("totalBytes", 0L)
        val maxBytes = maxArtifactBytes(provider)
        require(expectedBytes in 1L..maxBytes) {
            "File size must be between 1 byte and ${maxBytes / (1024 * 1024)} MB."
        }
        val dir = runtimeProjectDir(provider.packageName)
        check(dir.mkdirs() || dir.isDirectory) { "Could not prepare storage for ${provider.name}." }
        val uploadId = UUID.randomUUID().toString()
        val staging = File(dir, ".upload-$uploadId.part")
        staging.delete()
        activeUploads[uploadId] = UploadSession(
            uploadId = uploadId,
            packageName = provider.packageName,
            fileName = fileName,
            stagingFile = staging,
            maxBytes = maxBytes,
        )
        return JSONObject()
            .put("ok", true)
            .put("uploadId", uploadId)
            .put("fileName", fileName)
            .put("maxBytes", maxBytes)
    }

    private fun handleUploadChunk(provider: DiscoveredV2Runtime, body: JSONObject): JSONObject {
        val uploadId = body.optString("uploadId").trim()
        val session = activeUploads[uploadId]
            ?.takeIf { it.packageName == provider.packageName }
            ?: throw IllegalArgumentException("Upload session expired or not found. Try uploading again.")
        val encoded = body.optString("content")
        require(encoded.isNotEmpty()) { "Upload chunk is empty." }
        val chunk = runCatching { Base64.decode(encoded, Base64.DEFAULT) }
            .getOrElse { throw IllegalArgumentException("Upload chunk encoding is invalid.") }
        synchronized(session) {
            val nextTotal = session.writtenBytes + chunk.size
            if (nextTotal > session.maxBytes) {
                activeUploads.remove(uploadId)
                session.stagingFile.delete()
                throw IllegalArgumentException(
                    "Uploaded file exceeds the ${session.maxBytes / (1024 * 1024)} MB limit.",
                )
            }
            FileOutputStream(session.stagingFile, true).use { out ->
                out.write(chunk)
            }
            session.writtenBytes = nextTotal
        }
        return JSONObject()
            .put("ok", true)
            .put("uploadId", uploadId)
            .put("writtenBytes", session.writtenBytes)
    }

    private fun handleUploadFinish(provider: DiscoveredV2Runtime, body: JSONObject): JSONObject {
        val uploadId = body.optString("uploadId").trim()
        val session = activeUploads.remove(uploadId)
            ?.takeIf { it.packageName == provider.packageName }
            ?: throw IllegalArgumentException("Upload session expired or not found. Try uploading again.")
        val autoStart = body.optBoolean("autoStart", false)
        if (!session.stagingFile.isFile || session.writtenBytes <= 0L) {
            session.stagingFile.delete()
            throw IllegalArgumentException("Uploaded file is empty.")
        }
        val dir = runtimeProjectDir(provider.packageName)
        val destination = File(dir, session.fileName)
        check(destination.canonicalFile.parentFile == dir.canonicalFile) { "Invalid destination path." }
        Files.move(
            session.stagingFile.toPath(),
            destination.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
        writeUploadedArtifactMeta(dir, session.fileName, destination.length())

        val startedPayload = if (autoStart) startUploadedArtifact(provider, destination) else null
        return JSONObject()
            .put("ok", true)
            .put("id", provider.id)
            .put("packageName", provider.packageName)
            .put("fileName", session.fileName)
            .put("bytes", destination.length())
            .put("started", startedPayload != null)
            .put(
                "message",
                if (startedPayload != null) {
                    "${session.fileName} uploaded and starting in ${provider.name}."
                } else {
                    "${session.fileName} uploaded and ready to run in ${provider.name}."
                },
            )
    }

    private fun handleRunUploaded(provider: DiscoveredV2Runtime): JSONObject {
        val artifact = readUploadedArtifact(provider.packageName)
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "v2_no_artifact")
                .put("message", "Upload a ${expectedExtensionLabel(provider)} file first.")
        return startUploadedArtifact(provider, artifact.file)
    }

    private fun handleRunLastOrUploaded(provider: DiscoveredV2Runtime): JSONObject {
        val uploaded = readUploadedArtifact(provider.packageName)
        val listFields = invokeRuntimeAction(provider, mapOf("action" to "list"))
        val hasStored = parseArtifactsList(provider, listFields.orEmpty()).isNotEmpty()
        if (!hasStored && uploaded != null) {
            return startUploadedArtifact(provider, uploaded.file)
        }
        stopIfRunning(provider)
        pinRuntimeConnection(provider)
        val fields = invokeRuntimeAction(provider, mapOf("action" to "runLast"))
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "v2_unreachable")
                .put("message", unreachableMessage(provider))
        return buildActionPayload(provider, "runLast", fields)
    }

    private fun handleRunStoredArtifact(provider: DiscoveredV2Runtime, body: JSONObject): JSONObject {
        val artifactId = body.optString("artifactId").trim()
        require(artifactId.isNotEmpty() && artifactId.length <= 128) {
            "Choose a stored ${expectedExtensionLabel(provider)} to run."
        }
        val rawArgs = body.optString("arguments").trim()
        stopIfRunning(provider)
        pinRuntimeConnection(provider)
        val request = buildMap {
            put("action", "run")
            if (provider.isPython) put("scriptId", artifactId) else put("jarId", artifactId)
            if (rawArgs.isNotEmpty()) put("arguments", rawArgs.take(2048))
        }
        val fields = invokeRuntimeAction(provider, request)
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "v2_unreachable")
                .put("message", unreachableMessage(provider))
        return buildActionPayload(provider, "run", fields)
    }

    private fun handleListArtifacts(provider: DiscoveredV2Runtime): JSONObject {
        val fields = invokeRuntimeAction(provider, mapOf("action" to "list"))
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "v2_unreachable")
                .put("message", unreachableMessage(provider))
        val payload = buildActionPayload(provider, "list", fields)
        val artifactsArray = JSONArray()
        parseArtifactsList(provider, fields).forEach { artifactsArray.put(it) }
        payload.put("artifacts", artifactsArray)
        readUploadedArtifact(provider.packageName)?.let { uploaded ->
            payload.put("uploadedName", uploaded.fileName)
            payload.put("uploadedBytes", uploaded.sizeBytes)
        }
        return payload
    }

    private fun startUploadedArtifact(provider: DiscoveredV2Runtime, file: File): JSONObject {
        check(file.isFile) { "Uploaded file is no longer available on the phone." }
        stopIfRunning(provider)
        pinRuntimeConnection(provider)
        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.runtime-files",
            file,
        )
        appContext.grantUriPermission(
            provider.packageName,
            contentUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        val binderReply = invokeRuntimeAction(
            provider,
            mapOf("action" to "importUri", "uri" to contentUri.toString()),
        )
        val binderAccepted = binderReply != null &&
            binderReply["status"] != "error" &&
            binderReply["status"] != "failed"
        if (!binderAccepted) {
            val runAction = when {
                provider.isPython -> ACTION_PYTHON_RUN_SCRIPT
                provider.isOpenJdk -> ACTION_OPENJDK_RUN_JAR
                else -> error("Unsupported runnable v2 runtime.")
            }
            val intent = Intent(runAction)
                .setComponent(ComponentName(provider.packageName, provider.serviceClassName))
                .setData(contentUri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startForegroundRuntimeService(intent)
        }
        return JSONObject()
            .put("ok", true)
            .put("id", provider.id)
            .put("packageName", provider.packageName)
            .put("status", "starting")
            .put("fileName", file.name)
            .put("message", "Importing ${file.name} and starting ${provider.name}...")
    }

    private fun stopIfRunning(provider: DiscoveredV2Runtime) {
        val status = withBoundRuntime(provider, timeoutMs = 2_500L) { runtime ->
            runCatching { LinkoraModuleWire.decode(runtime.status("")) }.getOrNull()
        }
        if (status?.get("status")?.equals("running", ignoreCase = true) == true) {
            invokeRuntimeAction(provider, mapOf("action" to "stop"))
        }
    }

    private fun parseArtifactsList(
        provider: DiscoveredV2Runtime,
        fields: Map<String, String>,
    ): List<JSONObject> {
        val raw = when {
            provider.isPython -> fields["scripts"].orEmpty()
            provider.isOpenJdk -> fields["jars"].orEmpty()
            else -> fields["scripts"] ?: fields["jars"] ?: ""
        }
        return raw.lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 2) return@mapNotNull null
                JSONObject()
                    .put("id", parts[0])
                    .put("name", parts[1])
                    .put("sizeBytes", parts.getOrNull(2)?.toLongOrNull() ?: 0L)
            }
            .toList()
    }

    private fun sanitizeArtifactName(rawName: String, provider: DiscoveredV2Runtime): String {
        val base = rawName.replace('\\', '/').substringAfterLast('/').trim()
        require(base.isNotEmpty() && base.length <= 128) { "Invalid file name." }
        require(base.matches(SAFE_FILENAME)) {
            "File name may only contain letters, numbers, dots, hyphens, and underscores."
        }
        require(!base.startsWith('.')) { "Hidden filenames are not allowed." }
        when {
            provider.isPython -> require(base.lowercase().endsWith(".py")) {
                "Python runtime expects a .py script file."
            }
            provider.isOpenJdk -> require(base.lowercase().endsWith(".jar")) {
                "OpenJDK runtime expects a runnable .jar file."
            }
        }
        return base
    }

    private fun maxArtifactBytes(provider: DiscoveredV2Runtime): Long = when {
        provider.isPython -> MAX_PYTHON_SCRIPT_BYTES
        provider.isOpenJdk -> MAX_JAR_BYTES
        else -> MAX_PYTHON_SCRIPT_BYTES
    }

    private fun expectedExtensionLabel(provider: DiscoveredV2Runtime): String = when {
        provider.isPython -> ".py script"
        provider.isOpenJdk -> ".jar file"
        else -> "file"
    }

    private fun runtimeProjectDir(packageName: String): File {
        val safeDirName = packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(projectsRoot, safeDirName)
    }

    private fun writeUploadedArtifactMeta(dir: File, fileName: String, sizeBytes: Long) {
        val meta = JSONObject()
            .put("fileName", fileName)
            .put("sizeBytes", sizeBytes)
            .put("updatedAtMs", System.currentTimeMillis())
        File(dir, META_FILE_NAME).writeText(meta.toString())
    }

    private fun readUploadedArtifact(packageName: String): UploadedArtifactMeta? {
        val dir = runtimeProjectDir(packageName)
        val metaFile = File(dir, META_FILE_NAME)
        if (!metaFile.isFile) return null
        return runCatching {
            val json = JSONObject(metaFile.readText())
            val name = json.optString("fileName").trim()
            if (name.isEmpty()) return null
            val target = File(dir, name)
            if (!target.isFile) return null
            UploadedArtifactMeta(name, target.length(), target)
        }.getOrNull()
    }

    private fun pruneExpiredUploads() {
        val cutoff = System.currentTimeMillis() - UPLOAD_SESSION_TTL_MS
        activeUploads.entries.removeIf { (_, session) ->
            if (session.createdAtMs < cutoff) {
                session.stagingFile.delete()
                true
            } else {
                false
            }
        }
    }

    private fun handlePostgresTables(provider: DiscoveredV2Runtime): JSONObject {
        val sql =
            "SELECT table_schema || E'\\t' || table_name || E'\\t' || table_type " +
                "FROM information_schema.tables " +
                "WHERE table_schema NOT IN ('pg_catalog', 'information_schema') " +
                "ORDER BY table_schema, table_name LIMIT 200;"
        val fields = invokeRuntimeAction(provider, mapOf("action" to "sql", "query" to sql))
            ?: return JSONObject().put("ok", false).put("error", "v2_unreachable").put("message", "Could not connect to PostgreSQL.")
        if (fields["status"] != "ok") {
            return JSONObject()
                .put("ok", false)
                .put("error", "pg_query_failed")
                .put("message", fields["output"] ?: fields["message"] ?: "Could not list PostgreSQL tables.")
        }
        val tables = JSONArray()
        fields["output"].orEmpty().lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .forEach { line ->
                val parts = line.split('\t')
                if (parts.size >= 2) {
                    tables.put(
                        JSONObject()
                            .put("schema", parts[0])
                            .put("name", parts[1])
                            .put("type", parts.getOrElse(2) { "BASE TABLE" }),
                    )
                }
            }
        return JSONObject()
            .put("ok", true)
            .put("packageName", provider.packageName)
            .put("tables", tables)
    }

    private fun handlePostgresTablePreview(
        provider: DiscoveredV2Runtime,
        schema: String,
        table: String,
    ): JSONObject {
        if (table.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "pg_invalid_table").put("message", "Table name is required.")
        }
        val existing = handlePostgresTables(provider)
        if (!existing.optBoolean("ok", false)) return existing
        val tableArray = existing.optJSONArray("tables") ?: JSONArray()
        var matched = false
        for (i in 0 until tableArray.length()) {
            val item = tableArray.optJSONObject(i) ?: continue
            if (item.optString("schema") == schema && item.optString("name") == table) {
                matched = true
                break
            }
        }
        if (!matched) {
            return JSONObject().put("ok", false).put("error", "pg_table_not_found").put("message", "Table $schema.$table was not found.")
        }
        val quoted = "${quoteIdent(schema)}.${quoteIdent(table)}"
        val sql = "SELECT row_to_json(t) FROM (SELECT * FROM $quoted LIMIT 100) t;"
        val fields = invokeRuntimeAction(provider, mapOf("action" to "sql", "query" to sql))
            ?: return JSONObject().put("ok", false).put("error", "v2_unreachable").put("message", "Could not connect to PostgreSQL.")
        if (fields["status"] != "ok") {
            return JSONObject()
                .put("ok", false)
                .put("error", "pg_preview_failed")
                .put("message", fields["output"] ?: fields["message"] ?: "Could not preview table.")
        }
        val columns = LinkedHashSet<String>()
        val rowObjects = mutableListOf<JSONObject>()
        fields["output"].orEmpty().lineSequence()
            .map(String::trim)
            .filter { it.startsWith("{") && it.endsWith("}") }
            .forEach { line ->
                runCatching { JSONObject(line) }.getOrNull()?.let { obj ->
                    val keys = obj.keys()
                    while (keys.hasNext()) columns.add(keys.next())
                    rowObjects.add(obj)
                }
            }
        val colList = columns.toList()
        val columnsJson = JSONArray()
        colList.forEach { columnsJson.put(it) }
        val rowsJson = JSONArray()
        rowObjects.forEach { obj ->
            val row = JSONArray()
            colList.forEach { col ->
                val value = if (obj.isNull(col)) JSONObject.NULL else obj.opt(col)
                row.put(value)
            }
            rowsJson.put(row)
        }
        return JSONObject()
            .put("ok", true)
            .put("schema", schema)
            .put("table", table)
            .put("columns", columnsJson)
            .put("rows", rowsJson)
            .put("truncated", rowObjects.size >= 100)
    }

    private fun quoteIdent(identifier: String): String =
        "\"${identifier.replace("\"", "\"\"")}\""

    private fun pinRuntimeConnection(provider: DiscoveredV2Runtime) {
        if (pinnedConnections.containsKey(provider.packageName)) return
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
            override fun onServiceDisconnected(name: ComponentName?) {
                pinnedConnections.remove(provider.packageName)
            }
        }
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
            .setComponent(ComponentName(provider.packageName, provider.serviceClassName))
        val bound = runCatching {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (bound) {
            pinnedConnections.putIfAbsent(provider.packageName, connection)?.let {
                runCatching { appContext.unbindService(connection) }
            }
        }
    }

    private fun unpinRuntimeConnection(packageName: String) {
        pinnedConnections.remove(packageName)?.let { connection ->
            runCatching { appContext.unbindService(connection) }
        }
    }

    private fun ensurePostgresForegroundReady(provider: DiscoveredV2Runtime) {
        val startIntent = Intent()
            .setComponent(ComponentName(provider.packageName, provider.serviceClassName))
            .setAction("top.linkora.runtime.postgresql.START")
        runCatching { startForegroundRuntimeService(startIntent) }
    }

    private fun startForegroundRuntimeService(intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && error is ForegroundServiceStartNotAllowedException) {
                throw PcControlServerBlockedException(BACKGROUND_BLOCKED)
            }
            throw error
        }
    }

    private fun invokeRuntimeAction(
        provider: DiscoveredV2Runtime,
        request: Map<String, String>,
    ): Map<String, String>? = withBoundRuntime(provider) { runtime ->
        LinkoraModuleWire.decode(runtime.execute(LinkoraModuleWire.encode(request)))
    }

    private fun <T> withBoundRuntime(
        provider: DiscoveredV2Runtime,
        timeoutMs: Long = BIND_TIMEOUT_MS,
        block: (ILinkoraRuntime) -> T,
    ): T? {
        val latch = CountDownLatch(1)
        var binder: ILinkoraRuntime? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binder = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                binder = null
            }
        }
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
            .setComponent(ComponentName(provider.packageName, provider.serviceClassName))
        val bound = runCatching {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) return null
        return try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return null
            val service = binder ?: return null
            block(service)
        } finally {
            runCatching { appContext.unbindService(connection) }
        }
    }

    private fun buildActionPayload(
        provider: DiscoveredV2Runtime,
        action: String,
        fields: Map<String, String>,
    ): JSONObject {
        val status = fields["status"].orEmpty()
        val ok = status != "error" && status != "failed"
        return JSONObject().apply {
            put("ok", ok)
            put("id", provider.id)
            put("packageName", provider.packageName)
            put("action", action)
            put("status", status.ifEmpty { if (ok) "ok" else "error" })
            fields["message"]?.let { put("message", it.take(512)) }
            fields["output"]?.let { put("output", it.take(MAX_OUTPUT_CHARS)) }
            fields["host"]?.let { put("host", it) }
            fields["port"]?.let { put("port", it) }
            fields["pid"]?.let { put("pid", it) }
            (fields["version"] ?: fields["runtimeVersion"])?.let { put("version", it) }
            fields["exitCode"]?.let { put("exitCode", it) }
            fields["jarId"]?.let { put("jarId", it) }
            fields["jarName"]?.let { put("jarName", it) }
            fields["scriptId"]?.let { put("scriptId", it) }
            fields["scriptName"]?.let { put("scriptName", it) }
            fields["jars"]?.let { put("jars", it) }
            fields["scripts"]?.let { put("scripts", it) }
        }
    }

    private fun unreachableMessage(provider: DiscoveredV2Runtime): String =
        "Could not connect to ${provider.name}. Open ${provider.name} once on your phone (or allow AutoStart in phone settings) and try again."

    private fun errorResult(statusCode: Int, code: String, message: String, subject: String): ActionResult =
        ActionResult(
            statusCode = statusCode,
            jsonBody = JSONObject()
                .put("ok", false)
                .put("error", code)
                .put("message", message)
                .toString(),
            auditSubject = subject,
            ok = false,
        )

    private companion object {
        const val BIND_TIMEOUT_MS = 8_000L
        const val MAX_SQL_CHARS = 16 * 1024
        const val MAX_OUTPUT_CHARS = 24 * 1024
        const val MAX_PYTHON_SCRIPT_BYTES = 8L * 1024 * 1024
        const val MAX_JAR_BYTES = 32L * 1024 * 1024
        const val UPLOAD_SESSION_TTL_MS = 15L * 60 * 1000
        const val META_FILE_NAME = ".entry.json"
        const val ACTION_PYTHON_RUN_SCRIPT = "top.linkora.runtime.python.RUN_SCRIPT"
        const val ACTION_PYTHON_RUN_STORED = "top.linkora.runtime.python.RUN_STORED_SCRIPT"
        const val EXTRA_PYTHON_SCRIPT_ID = "scriptId"
        const val ACTION_OPENJDK_RUN_JAR = "top.linkora.runtime.openjdk.RUN_JAR"
        const val ACTION_OPENJDK_RUN_STORED = "top.linkora.runtime.openjdk.RUN_STORED_JAR"
        const val EXTRA_OPENJDK_JAR_ID = "jarId"
        const val BACKGROUND_BLOCKED =
            "Android blocked starting this runtime while Linkora was in the background. Open Linkora on the phone and try again."
        val SAFE_FILENAME = Regex("^[A-Za-z0-9._-]+$")
        val UPLOAD_ACTIONS = setOf("uploadBegin", "uploadChunk", "uploadFinish")
        val ALLOWED_ACTIONS = setOf(
            "status", "start", "stop", "restart", "logs", "runLast", "run",
            "runUploaded", "list", "sql", "tables", "table",
            "uploadBegin", "uploadChunk", "uploadFinish",
        )
    }
}
