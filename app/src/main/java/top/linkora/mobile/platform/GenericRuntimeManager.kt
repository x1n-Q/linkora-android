package top.linkora.mobile.platform

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.GenericRuntimeState
import top.linkora.module.contract.LinkoraModularContract
import top.linkora.module.contract.RuntimeHealthCheck
import top.linkora.module.contract.RuntimeHealthCheckType
import top.linkora.module.contract.RuntimeInvokeRequest
import top.linkora.module.contract.RuntimeInvokeResponse
import top.linkora.module.contract.RuntimeLogsRequest
import top.linkora.module.contract.RuntimeLogsResponse
import top.linkora.module.contract.RuntimePrepareRequest
import top.linkora.module.contract.RuntimeStartRequest
import top.linkora.module.contract.RuntimeStatusResponse
import top.linkora.module.contract.RuntimeStopRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class GenericRuntimeInstanceState(
    val runtime: DiscoveredGenericRuntime,
    val status: RuntimeStatusResponse = RuntimeStatusResponse(state = GenericRuntimeState.Idle, message = "Ready"),
    val logs: List<String> = emptyList(),
    val logCursor: Long = 0L,
    val prepareProgress: Int? = null,
    val prepareMessage: String? = null,
    val settings: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val lastActionMessage: String? = null,
    val lastError: String? = null,
)

/**
 * Core orchestrator for Generic Runtime Protocol (v3) runtimes.
 * Handles discovery, per-runtime settings persistence, port allocation,
 * ProjectDocumentsProvider URI grants, lifecycle orchestration, and health checks
 * without any language-specific code in Linkora Core.
 */
class GenericRuntimeManager(
    context: Context,
    private val registry: RuntimeRegistry = RuntimeRegistry(context),
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connections = ConcurrentHashMap<String, RuntimeConnection>()

    private val _runtimes = MutableStateFlow<Map<String, GenericRuntimeInstanceState>>(emptyMap())
    val runtimes: StateFlow<Map<String, GenericRuntimeInstanceState>> = _runtimes.asStateFlow()

    var developerModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEV_MODE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEV_MODE, value).apply()
            refreshDiscovery()
        }

    fun refreshDiscovery() {
        val discovered = registry.discoverRuntimes(includeUnlisted = developerModeEnabled)
        val current = _runtimes.value
        val next = linkedMapOf<String, GenericRuntimeInstanceState>()
        discovered.forEach { rt ->
            val id = rt.descriptor.id
            val existing = current[id]
            val savedSettings = loadSettings(rt)
            next[id] = existing?.copy(runtime = rt, settings = savedSettings)
                ?: GenericRuntimeInstanceState(runtime = rt, settings = savedSettings)
        }
        // Clean up connections for uninstalled runtimes
        connections.keys.filter { it !in next.keys }.forEach { removed ->
            connections.remove(removed)?.close()
        }
        _runtimes.value = next
    }

    fun loadSettings(runtime: DiscoveredGenericRuntime): Map<String, String> {
        val defaults = runtime.descriptor.settings.associate { spec ->
            spec.key to (spec.defaultValue ?: "")
        }.toMutableMap()
        val raw = prefs.getString("settings:${runtime.descriptor.id}", null)
        if (!raw.isNullOrBlank()) {
            runCatching { ContractJson.parseObject(raw) }.getOrNull()?.forEach { (k, v) ->
                if (v != null) defaults[k] = v.toString()
            }
        }
        return defaults
    }

    fun saveSettings(runtimeId: String, settings: Map<String, String>) {
        prefs.edit()
            .putString("settings:$runtimeId", ContractJson.stringify(settings))
            .apply()
        updateState(runtimeId) { it.copy(settings = settings, lastActionMessage = "Settings saved.", lastError = null) }
    }

    fun refreshStatusAndLogs(runtimeId: String) {
        scope.launch {
            val conn = connectionFor(runtimeId) ?: return@launch
            val statusRaw = conn.call(LinkoraModularContract.RuntimeVerbs.STATUS, "{}")
            val status = runCatching { RuntimeStatusResponse.fromJson(statusRaw) }.getOrNull()
            val cur = _runtimes.value[runtimeId]
            val logsRaw = conn.call(
                LinkoraModularContract.RuntimeVerbs.LOGS,
                RuntimeLogsRequest(cursor = cur?.logCursor ?: 0L, limit = 200).toJson(),
            )
            val logsResp = runCatching { RuntimeLogsResponse.fromJson(logsRaw) }.getOrNull()
            updateState(runtimeId) { state ->
                val mergedLogs = if (logsResp != null && logsResp.lines.isNotEmpty()) {
                    (state.logs + logsResp.lines).takeLast(1_000)
                } else {
                    state.logs
                }
                state.copy(
                    status = status ?: state.status,
                    logs = mergedLogs,
                    logCursor = logsResp?.nextCursor ?: state.logCursor,
                )
            }
        }
    }

    fun startRuntime(
        runtimeId: String,
        projectId: String = "default",
        projectDir: File? = null,
        entry: String? = null,
        bindHost: String = "127.0.0.1",
        extraEnv: Map<String, String> = emptyMap(),
    ) {
        scope.launch {
            val state = _runtimes.value[runtimeId] ?: return@launch
            val rt = state.runtime
            updateState(runtimeId) { it.copy(busy = true, lastError = null, lastActionMessage = null) }
            try {
                val conn = connectionFor(runtimeId)
                    ?: throw IllegalStateException("Runtime '$runtimeId' is not installed.")

                // Optional prepare step when a project directory is supplied
                if (projectDir != null && projectDir.isDirectory) {
                    ProjectDocumentsProvider.registerProjectRoot(projectId, projectDir)
                    val projectUri = ProjectDocumentsProvider.grantReadAccess(appContext, rt.packageName, projectId)
                    val prepRaw = conn.call(
                        LinkoraModularContract.RuntimeVerbs.PREPARE,
                        RuntimePrepareRequest(
                            projectId = projectId,
                            projectUri = projectUri.toString(),
                        ).toJson(),
                    )
                    val prepStatus = runCatching { RuntimeStatusResponse.fromJson(prepRaw) }.getOrNull()
                    if (prepStatus?.ok == false) {
                        throw IllegalStateException(prepStatus.message.ifBlank { "Prepare failed." })
                    }
                    waitForPrepareCompletion(conn)
                }

                val allocatedPort = if (rt.descriptor.needsPort) {
                    allocatePort(rt.descriptor.defaultPort)
                } else {
                    null
                }

                val mergedEnv = linkedMapOf<String, String>().apply {
                    putAll(extraEnv)
                    if (allocatedPort != null) {
                        put("PORT", allocatedPort.toString())
                        put("HOST", bindHost)
                    }
                }

                val startRaw = conn.call(
                    LinkoraModularContract.RuntimeVerbs.START,
                    RuntimeStartRequest(
                        projectId = projectId,
                        entry = entry ?: rt.descriptor.defaultEntry,
                        port = allocatedPort,
                        bindHost = bindHost,
                        env = mergedEnv,
                        settings = state.settings,
                    ).toJson(),
                )
                val status = RuntimeStatusResponse.fromJson(startRaw)
                if (!status.ok) {
                    throw IllegalStateException(status.message.ifBlank { "Failed to start ${rt.descriptor.name}." })
                }

                val hc = rt.descriptor.healthCheck
                if (hc != null && hc.type != RuntimeHealthCheckType.None && allocatedPort != null) {
                    val healthy = waitForHealthCheck(bindHost, allocatedPort, hc)
                    if (!healthy) {
                        updateState(runtimeId) {
                            it.copy(
                                status = status,
                                busy = false,
                                lastError = "Started, but health check (${hc.type.wireValue}) timed out on $bindHost:$allocatedPort.",
                            )
                        }
                        refreshStatusAndLogs(runtimeId)
                        return@launch
                    }
                }

                updateState(runtimeId) {
                    it.copy(
                        status = status,
                        busy = false,
                        prepareProgress = null,
                        prepareMessage = null,
                        lastActionMessage = status.message.ifBlank { "${rt.descriptor.name} running." },
                    )
                }
                refreshStatusAndLogs(runtimeId)
            } catch (err: Exception) {
                updateState(runtimeId) {
                    it.copy(busy = false, lastError = err.message ?: "Failed to start runtime.")
                }
                refreshStatusAndLogs(runtimeId)
            }
        }
    }

    fun stopRuntime(runtimeId: String, graceMs: Long = 3_000L) {
        scope.launch {
            val conn = connectionFor(runtimeId) ?: return@launch
            updateState(runtimeId) { it.copy(busy = true, lastError = null) }
            try {
                val raw = conn.call(
                    LinkoraModularContract.RuntimeVerbs.STOP,
                    RuntimeStopRequest(graceMs = graceMs).toJson(),
                )
                val status = RuntimeStatusResponse.fromJson(raw)
                updateState(runtimeId) {
                    it.copy(status = status, busy = false, lastActionMessage = "Stopped.")
                }
            } catch (err: Exception) {
                updateState(runtimeId) {
                    it.copy(busy = false, lastError = err.message ?: "Stop failed.")
                }
            }
        }
    }

    fun invokeAction(runtimeId: String, actionId: String, args: Map<String, String> = emptyMap()) {
        scope.launch {
            val conn = connectionFor(runtimeId) ?: return@launch
            updateState(runtimeId) { it.copy(busy = true, lastError = null, lastActionMessage = null) }
            try {
                val raw = conn.call(
                    LinkoraModularContract.RuntimeVerbs.INVOKE,
                    RuntimeInvokeRequest(action = actionId, args = args).toJson(),
                )
                val resp = RuntimeInvokeResponse.fromJson(raw)
                updateState(runtimeId) {
                    if (resp.ok) {
                        it.copy(busy = false, lastActionMessage = resp.message.ifBlank { "Action '$actionId' completed." })
                    } else {
                        it.copy(busy = false, lastError = resp.message.ifBlank { resp.error ?: "Action failed." })
                    }
                }
                refreshStatusAndLogs(runtimeId)
            } catch (err: Exception) {
                updateState(runtimeId) {
                    it.copy(busy = false, lastError = err.message ?: "Action '$actionId' failed.")
                }
            }
        }
    }

    private fun connectionFor(runtimeId: String): RuntimeConnection? {
        val rt = _runtimes.value[runtimeId]?.runtime ?: return null
        return connections.computeIfAbsent(runtimeId) {
            RuntimeConnection(appContext, rt) { type, payloadJson ->
                handleRuntimeEvent(runtimeId, type, payloadJson)
            }
        }
    }

    private fun handleRuntimeEvent(runtimeId: String, type: String, payloadJson: String) {
        when (type) {
            LinkoraModularContract.RuntimeEvents.STATE_CHANGED -> {
                val status = runCatching { RuntimeStatusResponse.fromJson(payloadJson) }.getOrNull() ?: return
                updateState(runtimeId) { it.copy(status = status) }
            }
            LinkoraModularContract.RuntimeEvents.PREPARE_PROGRESS -> {
                val obj = runCatching { ContractJson.parseObject(payloadJson) }.getOrNull() ?: return
                val pct = (obj["percent"] as? Number)?.toInt()
                val msg = obj["message"] as? String
                updateState(runtimeId) {
                    it.copy(prepareProgress = pct, prepareMessage = msg)
                }
            }
            LinkoraModularContract.RuntimeEvents.CRASHED -> {
                val obj = runCatching { ContractJson.parseObject(payloadJson) }.getOrNull()
                val exit = (obj?.get("exitCode") as? Number)?.toInt()
                updateState(runtimeId) {
                    it.copy(
                        busy = false,
                        lastError = "Runtime exited unexpectedly (code ${exit ?: -1}).",
                    )
                }
                refreshStatusAndLogs(runtimeId)
            }
        }
    }

    private fun waitForPrepareCompletion(conn: RuntimeConnection, timeoutMs: Long = 120_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val raw = conn.call(LinkoraModularContract.RuntimeVerbs.STATUS, "{}")
            val st = runCatching { RuntimeStatusResponse.fromJson(raw) }.getOrNull()
            when (st?.state) {
                GenericRuntimeState.Preparing -> Thread.sleep(250L)
                GenericRuntimeState.Failed -> throw IllegalStateException(st.message.ifBlank { "Prepare failed." })
                else -> return
            }
        }
        throw IllegalStateException("Timed out waiting for runtime workspace preparation.")
    }

    private fun waitForHealthCheck(host: String, port: Int, hc: RuntimeHealthCheck): Boolean {
        val targetHost = if (host == "0.0.0.0") "127.0.0.1" else host
        val deadline = System.currentTimeMillis() + hc.timeoutMs.toLong()
        while (System.currentTimeMillis() < deadline) {
            val ok = when (hc.type) {
                RuntimeHealthCheckType.Tcp -> runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress(targetHost, port), 500)
                        true
                    }
                }.getOrDefault(false)
                RuntimeHealthCheckType.Http -> runCatching {
                    val path = if (hc.path.startsWith("/")) hc.path else "/${hc.path}"
                    val conn = URL("http://$targetHost:$port$path").openConnection() as HttpURLConnection
                    conn.connectTimeout = 500
                    conn.readTimeout = 800
                    conn.requestMethod = "GET"
                    val code = conn.responseCode
                    conn.disconnect()
                    code in 200..499
                }.getOrDefault(false)
                RuntimeHealthCheckType.None -> true
            }
            if (ok) return true
            Thread.sleep(200L)
        }
        return false
    }

    internal fun allocatePort(preferred: Int?): Int {
        if (preferred != null && preferred in 1024..65535 && isPortFree(preferred)) {
            return preferred
        }
        for (port in 18080..18999) {
            if (isPortFree(port)) return port
        }
        return ServerSocket(0).use { it.localPort }
    }

    private fun isPortFree(port: Int): Boolean = runCatching {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("127.0.0.1", port))
            true
        }
    }.getOrDefault(false)

    private fun updateState(
        runtimeId: String,
        transform: (GenericRuntimeInstanceState) -> GenericRuntimeInstanceState,
    ) {
        val current = _runtimes.value
        val existing = current[runtimeId] ?: return
        val next = current.toMutableMap()
        next[runtimeId] = transform(existing)
        _runtimes.value = next
    }

    companion object {
        private const val PREFS_NAME = "linkora_generic_runtimes"
        private const val KEY_DEV_MODE = "developer_mode_unlisted"
    }
}
