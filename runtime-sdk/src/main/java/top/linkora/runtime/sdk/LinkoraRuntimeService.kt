package top.linkora.runtime.sdk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import top.linkora.module.contract.ContractErrorEnvelope
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.GenericRuntimeState
import top.linkora.module.contract.ILinkoraGenericRuntime
import top.linkora.module.contract.ILinkoraRuntimeListener
import top.linkora.module.contract.LinkoraErrorCode
import top.linkora.module.contract.LinkoraModularContract
import top.linkora.module.contract.LinkoraModuleFormatException
import top.linkora.module.contract.RuntimeDescriptor
import top.linkora.module.contract.RuntimeInvokeRequest
import top.linkora.module.contract.RuntimeInvokeResponse
import top.linkora.module.contract.RuntimeLogsRequest
import top.linkora.module.contract.RuntimePrepareRequest
import top.linkora.module.contract.RuntimeStartRequest
import top.linkora.module.contract.RuntimeStatusResponse
import top.linkora.module.contract.RuntimeStopRequest
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class StartSpec(
    val sessionId: String,
    val projectId: String,
    val entry: String?,
    val port: Int?,
    val bindHost: String,
    val env: Map<String, String>,
    val settings: Map<String, String>,
)

data class InvokeResult(
    val ok: Boolean,
    val message: String = "",
    val output: String = "",
    val sessionId: String? = null,
    val error: LinkoraErrorCode? = null,
) {
    companion object {
        fun success(message: String = "Done", output: String = "") =
            InvokeResult(ok = true, message = message, output = output)

        fun async(sessionId: String, message: String) =
            InvokeResult(ok = true, message = message, sessionId = sessionId)

        fun failure(message: String, output: String = "", error: LinkoraErrorCode = LinkoraErrorCode.RuntimeFailed) =
            InvokeResult(ok = false, message = message, output = output, error = error)

        fun unsupported(action: String = "") =
            InvokeResult(
                ok = false,
                message = if (action.isBlank()) "Unsupported action." else "Unsupported action '$action'.",
                error = LinkoraErrorCode.UnsupportedVerb,
            )
    }
}

/**
 * Base Android Service for any Linkora Generic Runtime (official or community).
 *
 * Subclasses ship `assets/linkora-runtime.json`, declare `<service>` with intent
 * action `top.linkora.runtime.v3.BIND`, and implement [onStart] (plus optional
 * [onPrepare] / [onInvoke]). The SDK handles caller verification, project sync,
 * foreground notification, orphan process reclamation, log buffering/streaming,
 * graceful stop, and lifecycle event callbacks.
 */
abstract class LinkoraRuntimeService : Service() {

    private val stateLock = Any()
    private val worker = Executors.newCachedThreadPool()
    private val logBuffer = RuntimeLogBuffer()
    private val listenerRef = AtomicReference<ILinkoraRuntimeListener?>(null)

    private lateinit var callerVerifier: CallerVerifier
    private lateinit var runtimeDescriptor: RuntimeDescriptor
    private var descriptorJsonCache: String = "{}"

    private var activeProcess: Process? = null
    private var activePid: Int? = null
    private var activeSessionId: String? = null
    private var activeProjectId: String? = null
    private var activePort: Int? = null
    private var activeBindHost: String? = null
    private var startedAtMs: Long? = null
    private var lastExitCode: Int? = null
    private var currentState: GenericRuntimeState = GenericRuntimeState.Idle
    private var currentMessage: String = "Ready"
    @Volatile
    private var stopRequested: Boolean = false

    /** Subclasses spawn and return the runtime OS process. */
    abstract fun onStart(spec: StartSpec, workDir: File): Process

    /** Optional hook invoked after project files are synced during `prepare`. */
    open fun onPrepare(
        projectId: String,
        workDir: File,
        emitProgress: (percent: Int, message: String) -> Unit,
    ) {
        // Default: no extra build/install step required.
    }

    /** Optional hook for custom actions declared in `linkora-runtime.json`'s `actions`. */
    open fun onInvoke(action: String, args: Map<String, String>, workDir: File): InvokeResult =
        InvokeResult.unsupported(action)

    /** Substring expected in `/proc/<pid>/cmdline` when reclaiming stale child processes. */
    open fun processCmdlineMarker(): String = applicationInfo.nativeLibraryDir

    /** Override to add additional trusted host signers for custom/dev builds. */
    open fun extraTrustedSigners(): Set<String> = emptySet()

    override fun onCreate() {
        super.onCreate()
        callerVerifier = CallerVerifier(
            context = applicationContext,
            trustedSignersSha256 = CallerVerifier.defaultTrustedSigners(applicationContext) + extraTrustedSigners(),
        )
        val raw = assets.open(LinkoraModularContract.ASSET_RUNTIME_DESCRIPTOR)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        runtimeDescriptor = RuntimeDescriptor.fromJson(raw)
        descriptorJsonCache = runtimeDescriptor.toJson()
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        stopActiveProcess(graceMs = 1_500L)
        logBuffer.closeAllSubscribers()
        worker.shutdownNow()
        super.onDestroy()
    }

    protected fun workspaceDir(projectId: String): File {
        val safeId = projectId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        return File(filesDir, "workspaces/$safeId").apply { mkdirs() }
    }

    protected fun pidFile(): File = File(filesDir, "runtime.pid")

    protected fun exec(workDir: File, vararg command: String, env: Map<String, String> = emptyMap()): Int {
        val proc = ProcessBuilder(*command)
            .directory(workDir)
            .apply { environment().putAll(env) }
            .redirectErrorStream(true)
            .start()
        BufferedReader(InputStreamReader(proc.inputStream)).useLines { seq ->
            seq.forEach { logBuffer.append(it) }
        }
        return proc.waitFor()
    }

    protected fun runLongTask(label: String, block: () -> Int): InvokeResult {
        val taskId = "task-${UUID.randomUUID().toString().take(8)}"
        logBuffer.append("[linkora] $label...")
        worker.execute {
            val code = runCatching(block).getOrElse { err ->
                logBuffer.append("[linkora] $label failed: ${err.message}")
                1
            }
            logBuffer.append("[linkora] $label finished (exit $code)")
            emitEvent(
                LinkoraModularContract.RuntimeEvents.PREPARE_PROGRESS,
                ContractJson.stringify(
                    linkedMapOf(
                        "sessionId" to taskId,
                        "percent" to 100,
                        "exitCode" to code,
                        "message" to "$label finished (exit $code)",
                    ),
                ),
            )
        }
        return InvokeResult.async(taskId, "$label started.")
    }

    private val binder = object : ILinkoraGenericRuntime.Stub() {
        override fun protocolVersion(): Int = LinkoraModularContract.PROTOCOL_VERSION

        override fun descriptor(): String {
            if (callerVerifier.verifyCallingUid() == null) {
                return ContractErrorEnvelope.encode(
                    LinkoraErrorCode.UnauthorizedCaller,
                    "Caller is not a verified Linkora Core host.",
                )
            }
            return descriptorJsonCache
        }

        override fun call(verb: String?, requestJson: String?): String {
            if (callerVerifier.verifyCallingUid() == null) {
                return ContractErrorEnvelope.encode(
                    LinkoraErrorCode.UnauthorizedCaller,
                    "Caller is not a verified Linkora Core host.",
                )
            }
            val safeVerb = verb?.trim().orEmpty()
            val safeReq = requestJson.orEmpty()
            return try {
                when (safeVerb) {
                    LinkoraModularContract.RuntimeVerbs.DESCRIBE -> descriptorJsonCache
                    LinkoraModularContract.RuntimeVerbs.PREPARE -> handlePrepare(safeReq)
                    LinkoraModularContract.RuntimeVerbs.START -> handleStart(safeReq)
                    LinkoraModularContract.RuntimeVerbs.STOP -> handleStop(safeReq)
                    LinkoraModularContract.RuntimeVerbs.STATUS -> handleStatus()
                    LinkoraModularContract.RuntimeVerbs.LOGS -> handleLogs(safeReq)
                    LinkoraModularContract.RuntimeVerbs.INVOKE -> handleInvoke(safeReq)
                    else -> ContractErrorEnvelope.encode(
                        LinkoraErrorCode.UnsupportedVerb,
                        "Unsupported runtime verb '$safeVerb'.",
                    )
                }
            } catch (err: LinkoraModuleFormatException) {
                ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, err.message ?: "Invalid request.")
            } catch (err: IllegalArgumentException) {
                ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, err.message ?: "Invalid request.")
            } catch (err: Exception) {
                ContractErrorEnvelope.encode(LinkoraErrorCode.RuntimeFailed, err.message ?: "Runtime call failed.")
            }
        }

        override fun openLogStream(sessionId: String?): ParcelFileDescriptor? {
            if (callerVerifier.verifyCallingUid() == null) return null
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            val out = ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)
            logBuffer.attachSubscriber(out, replayLines = 80)
            return readEnd
        }

        override fun setListener(listener: ILinkoraRuntimeListener?) {
            if (callerVerifier.verifyCallingUid() == null) return
            listenerRef.set(listener)
        }
    }

    private fun handlePrepare(requestJson: String): String {
        val req = RuntimePrepareRequest.fromJson(requestJson)
        val sessionId = "prep-${UUID.randomUUID().toString().take(8)}"
        val workDir = workspaceDir(req.projectId)
        synchronized(stateLock) {
            if (currentState == GenericRuntimeState.Preparing) {
                return ContractErrorEnvelope.encode(LinkoraErrorCode.Busy, "Prepare is already running.")
            }
            activeProjectId = req.projectId
            currentState = GenericRuntimeState.Preparing
            currentMessage = "Syncing project files..."
        }
        emitStateChanged()

        worker.execute {
            try {
                val summary = ProjectSyncHelper.syncFromProvider(
                    resolver = contentResolver,
                    projectUriString = req.projectUri,
                    workDir = workDir,
                ) { pct, msg ->
                    logBuffer.append("[prepare] $msg")
                    emitEvent(
                        LinkoraModularContract.RuntimeEvents.PREPARE_PROGRESS,
                        ContractJson.stringify(
                            linkedMapOf(
                                "sessionId" to sessionId,
                                "projectId" to req.projectId,
                                "percent" to pct,
                                "message" to msg,
                            ),
                        ),
                    )
                }
                onPrepare(req.projectId, workDir) { pct, msg ->
                    logBuffer.append("[prepare] $msg")
                    emitEvent(
                        LinkoraModularContract.RuntimeEvents.PREPARE_PROGRESS,
                        ContractJson.stringify(
                            linkedMapOf(
                                "sessionId" to sessionId,
                                "projectId" to req.projectId,
                                "percent" to pct,
                                "message" to msg,
                            ),
                        ),
                    )
                }
                synchronized(stateLock) {
                    if (currentState == GenericRuntimeState.Preparing) {
                        currentState = GenericRuntimeState.Idle
                        currentMessage = "Prepared ${summary.totalFiles} files (${summary.copiedCount} updated)"
                    }
                }
                emitStateChanged()
            } catch (err: Exception) {
                logBuffer.append("[prepare] ERROR: ${err.message}")
                synchronized(stateLock) {
                    currentState = GenericRuntimeState.Failed
                    currentMessage = err.message ?: "Prepare failed."
                }
                emitStateChanged()
            }
        }

        return RuntimeStatusResponse(
            ok = true,
            sessionId = sessionId,
            projectId = req.projectId,
            state = GenericRuntimeState.Preparing,
            message = "Preparing workspace...",
        ).toJson()
    }

    private fun handleStart(requestJson: String): String {
        val req = RuntimeStartRequest.fromJson(requestJson)
        val sessionId = "run-${UUID.randomUUID().toString().take(8)}"
        val workDir = workspaceDir(req.projectId)

        synchronized(stateLock) {
            if (activeProcess?.isAlive == true) {
                stopActiveProcessLocked(graceMs = 2_000L)
            }
            // Safe stale-daemon reclamation after APK updates
            if (ProcessInspector.reclaimStaleProcess(pidFile(), processCmdlineMarker())) {
                logBuffer.append("[linkora] Reclaimed stale runtime process from previous session.")
            }
            stopRequested = false
            activeSessionId = sessionId
            activeProjectId = req.projectId
            activePort = req.port
            activeBindHost = req.bindHost
            lastExitCode = null
            currentState = GenericRuntimeState.Starting
            currentMessage = "Starting ${runtimeDescriptor.name}..."
        }
        startForegroundSafe("${runtimeDescriptor.name} starting...")
        emitStateChanged()

        val spec = StartSpec(
            sessionId = sessionId,
            projectId = req.projectId,
            entry = req.entry ?: runtimeDescriptor.defaultEntry,
            port = req.port ?: runtimeDescriptor.defaultPort,
            bindHost = req.bindHost,
            env = req.env,
            settings = req.settings,
        )

        return try {
            val process = onStart(spec, workDir)
            val pid = ProcessInspector.extractPid(process)
            if (pid != null && pid > 0) {
                runCatching { pidFile().writeText(pid.toString()) }
            }
            val now = System.currentTimeMillis()
            synchronized(stateLock) {
                activeProcess = process
                activePid = pid
                startedAtMs = now
                currentState = GenericRuntimeState.Running
                currentMessage = if (spec.port != null) {
                    "Running on ${spec.bindHost}:${spec.port}"
                } else {
                    "Running (${runtimeDescriptor.name})"
                }
            }
            startForegroundSafe(currentMessage)
            emitStateChanged()

            // Pump stdout/stderr asynchronously
            worker.execute {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream)).useLines { lines ->
                        lines.forEach { logBuffer.append(it) }
                    }
                }
            }

            // Watch process exit
            worker.execute {
                val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
                var crashed = false
                synchronized(stateLock) {
                    if (activeSessionId == sessionId) {
                        activeProcess = null
                        activePid = null
                        lastExitCode = exitCode
                        runCatching { pidFile().delete() }
                        if (stopRequested || exitCode == 0) {
                            currentState = GenericRuntimeState.Idle
                            currentMessage = if (stopRequested) "Stopped." else "Exited cleanly (code 0)."
                        } else {
                            crashed = true
                            currentState = GenericRuntimeState.Failed
                            currentMessage = "Exited with code $exitCode."
                        }
                    }
                }
                stopForegroundSafe()
                emitStateChanged()
                if (crashed) {
                    emitEvent(
                        LinkoraModularContract.RuntimeEvents.CRASHED,
                        ContractJson.stringify(
                            linkedMapOf(
                                "sessionId" to sessionId,
                                "projectId" to req.projectId,
                                "exitCode" to exitCode,
                                "lastLines" to logBuffer.tail(15),
                            ),
                        ),
                    )
                }
            }

            handleStatus()
        } catch (err: Exception) {
            logBuffer.append("[linkora] Failed to start: ${err.message}")
            synchronized(stateLock) {
                activeProcess = null
                activePid = null
                currentState = GenericRuntimeState.Failed
                currentMessage = err.message ?: "Failed to start runtime."
            }
            stopForegroundSafe()
            emitStateChanged()
            ContractErrorEnvelope.encode(LinkoraErrorCode.RuntimeFailed, currentMessage)
        }
    }

    private fun handleStop(requestJson: String): String {
        val req = RuntimeStopRequest.fromJson(requestJson)
        stopActiveProcess(req.graceMs)
        return handleStatus()
    }

    private fun stopActiveProcess(graceMs: Long) {
        synchronized(stateLock) {
            stopActiveProcessLocked(graceMs)
        }
        stopForegroundSafe()
        emitStateChanged()
    }

    private fun stopActiveProcessLocked(graceMs: Long) {
        stopRequested = true
        val proc = activeProcess
        val pid = activePid
        if (proc != null && proc.isAlive) {
            currentState = GenericRuntimeState.Stopping
            currentMessage = "Stopping..."
            proc.destroy()
            val exited = runCatching { proc.waitFor(graceMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!exited && proc.isAlive) {
                proc.destroyForcibly()
                runCatching { proc.waitFor(1_000L, TimeUnit.MILLISECONDS) }
            }
        } else if (pid != null && ProcessInspector.isAlive(pid)) {
            ProcessInspector.reclaimStaleProcess(pidFile(), processCmdlineMarker(), graceMs)
        }
        activeProcess = null
        activePid = null
        startedAtMs = null
        runCatching { pidFile().delete() }
        currentState = GenericRuntimeState.Idle
        currentMessage = "Stopped."
    }

    private fun handleStatus(): String = synchronized(stateLock) {
        val alive = activeProcess?.isAlive == true
        val pid = if (alive) activePid else null
        val rssKb = pid?.let(ProcessInspector::readRssKb)
        val uptimeMs = if (alive && startedAtMs != null) {
            (System.currentTimeMillis() - startedAtMs!!).coerceAtLeast(0L)
        } else {
            null
        }
        RuntimeStatusResponse(
            ok = true,
            sessionId = activeSessionId,
            projectId = activeProjectId,
            state = currentState,
            pid = pid,
            port = if (alive) activePort else null,
            bindHost = if (alive) activeBindHost else null,
            uptimeMs = uptimeMs,
            rssKb = rssKb,
            exitCode = lastExitCode,
            message = currentMessage,
        ).toJson()
    }

    private fun handleLogs(requestJson: String): String {
        val req = RuntimeLogsRequest.fromJson(requestJson)
        return logBuffer.read(req.cursor, req.limit).toJson()
    }

    private fun handleInvoke(requestJson: String): String {
        val req = RuntimeInvokeRequest.fromJson(requestJson)
        val workDir = workspaceDir(req.projectId ?: activeProjectId ?: "default")
        val result = onInvoke(req.action, req.args, workDir)
        return RuntimeInvokeResponse(
            ok = result.ok,
            message = result.message,
            output = result.output,
            sessionId = result.sessionId,
            error = result.error?.wireValue,
        ).toJson()
    }

    private fun emitStateChanged() {
        val payload = handleStatus()
        emitEvent(LinkoraModularContract.RuntimeEvents.STATE_CHANGED, payload)
    }

    private fun emitEvent(type: String, payloadJson: String) {
        val listener = listenerRef.get() ?: return
        runCatching { listener.onEvent(type, payloadJson) }
            .onFailure { listenerRef.compareAndSet(listener, null) }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Linkora Runtime",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundSafe(contentText: String) {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle(runtimeDescriptor.name)
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun stopForegroundSafe() {
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    companion object {
        private const val CHANNEL_ID = "linkora_generic_runtime"
        private const val NOTIFICATION_ID = 49101
    }
}
