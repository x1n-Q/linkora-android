package top.linkora.pccontrol.contract.transport

import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlFormatException

/** Read-only facts the phone is willing to hand to a paired PC. */
data class PcControlSnapshot(
    val generatedAtEpochMs: Long,
    val projects: PcControlProjects,
    val runtimes: List<PcControlRuntime>,
    val logs: PcControlLogTail,
    val database: PcControlDatabase,
    val overview: PcControlOverview? = null,
    val processes: List<PcControlProcess> = emptyList(),
    val processesScopeNote: String = DEFAULT_PROCESS_SCOPE_NOTE,
    val storage: PcControlStorage? = null,
    val network: PcControlNetwork? = null,
    val events: List<PcControlAuditEvent> = emptyList(),
    val devices: PcControlDeviceInfo? = null,
    val settings: PcControlPhoneSettings? = null,
) {
    companion object {
        const val DEFAULT_PROCESS_SCOPE_NOTE =
            "Non-root Android scope: shows Linkora-owned processes only; third-party apps and global CPU totals require root."
    }
}

data class PcControlOverview(
    val deviceModel: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdkInt: Int,
    val abis: List<String>,
    val appVersion: String,
    val appVersionCode: Long,
    val appUptimeSeconds: Long,
    val ramTotalBytes: Long?,
    val ramAvailableBytes: Long?,
    val ramLowMemory: Boolean?,
    val storageTotalBytes: Long?,
    val storageAvailableBytes: Long?,
    val batteryPercent: Int?,
    val batteryCharging: Boolean?,
    val batteryTemperatureC: Double?,
    val thermalStatus: String?,
    val activeProjectName: String,
    val activeProjectKind: String,
    val activeServerRunning: Boolean,
    val hostingAccess: String,
    val localNetworkUrl: String?,
    val tunnelState: String,
    val tunnelHostname: String?,
    val pairedClientsCount: Int,
    val nonRootScope: String,
)

data class PcControlProjects(
    val active: String,
    val items: List<PcControlProject>,
)

data class PcControlProject(
    val name: String,
    val kind: String,
    val visibleLocation: String,
    val entryPoint: String?,
    val fileCount: Int,
    val files: List<String>,
    val localUrl: String?,
    val isStarter: Boolean,
    val launchCommand: String? = null,
    val availableCommands: List<String> = emptyList(),
    val hasDependencies: Boolean = false,
    val sqliteDrivers: List<String> = emptyList(),
    val runtimeReady: Boolean = true,
    val running: Boolean = false,
    val uptimeSeconds: Long? = null,
    val memoryMb: Long? = null,
    val storageBytes: Long? = null,
    val available: Boolean = true,
    val unavailableReason: String? = null,
)

data class PcControlRuntime(
    val id: String,
    val phase: String,
    val message: String,
    val running: Boolean,
    val displayName: String = id,
    val installState: String = "unknown",
    val version: String? = null,
    val packageName: String? = null,
    val uptimeSeconds: Long? = null,
    val memoryMb: Long? = null,
    val port: Int? = null,
    val capabilities: List<String> = emptyList(),
    val protocol: Int = 1,
)

data class PcControlProcess(
    val pid: Int,
    val parentPid: Int?,
    val role: String,
    val name: String,
    val state: String,
    val threads: Int?,
    val rssKb: Long?,
    val uptimeSeconds: Long?,
    val command: String,
)

data class PcControlStorage(
    val volumeTotalBytes: Long?,
    val volumeAvailableBytes: Long?,
    val volumeFreeBytes: Long?,
    val appPrivateBytes: Long?,
    val nodeProjectsBytes: Long?,
    val phpProjectsBytes: Long?,
    val mariaDbDataBytes: Long?,
    val cacheBytes: Long?,
    val runtimeDownloadsBytes: Long?,
    val scopeNote: String,
)

data class PcControlNetworkInterface(
    val name: String,
    val ipv4: String?,
    val ipv6: String?,
    val siteLocal: Boolean,
    val up: Boolean,
)

data class PcControlPortBinding(
    val port: Int,
    val protocol: String,
    val service: String,
    val bindHost: String,
    val listening: Boolean,
    val scope: String,
)

data class PcControlNetwork(
    val hostingAccess: String,
    val bindHost: String,
    val localNetworkUrl: String?,
    val activeTransport: String,
    val interfaces: List<PcControlNetworkInterface>,
    val ports: List<PcControlPortBinding>,
    val tunnelState: String,
    val tunnelHostname: String?,
    val scopeNote: String,
)

data class PcControlLogTail(
    val lines: List<PcControlLogLine>,
    val total: Int,
    val truncated: Boolean,
)

data class PcControlLogLine(
    val source: String,
    val text: String,
    val timestampMs: Long? = null,
    val level: String? = null,
)

data class PcControlDatabase(
    val engine: String,
    val phase: String,
    val running: Boolean,
    val port: Int?,
    val message: String,
    val version: String? = null,
    val installState: String = "unknown",
    val host: String = "127.0.0.1",
    val databaseName: String? = null,
    val initialized: Boolean = false,
    val uptimeSeconds: Long? = null,
    val memoryMb: Long? = null,
    val tableCount: Int? = null,
)

data class PcControlPairedClientInfo(
    val clientId: String,
    val name: String,
    val pairedAtEpochMs: Long,
    val lastSeenAtEpochMs: Long?,
    val capabilities: List<String>,
    val isCurrent: Boolean,
)

data class PcControlDeviceInfo(
    val extensionInstalled: Boolean,
    val extensionPackage: String,
    val extensionVersion: String?,
    val extensionTrusted: Boolean,
    val protocolVersion: Int,
    val listenerState: String,
    val lanAddress: String?,
    val lanPort: Int,
    val sessionExpiresAtEpochMs: Long?,
    val pairedClients: List<PcControlPairedClientInfo>,
    val currentClientId: String?,
)

data class PcControlPhoneSettings(
    val appMode: String,
    val hostingAccess: String,
    val bindHost: String,
    val localPort: Int,
    val activeProjectKind: String,
    val launchCommand: String?,
    val appVersion: String,
    val protocolVersion: Int,
    val sessionDurationMinutes: Int,
    val extensionInstalled: Boolean,
)

/**
 * Renders a snapshot for one endpoint. Every string is redacted and bounded
 * here, so no caller can accidentally widen what leaves the phone.
 */
object PcControlEndpoints {
    /** One bounded payload for the phone-hosted dashboard's periodic refresh. */
    fun renderPanelSnapshot(snapshot: PcControlSnapshot): String = PcControlJson.obj(
        "overview" to render(PcControlPaths.OVERVIEW, emptyMap(), snapshot),
        "projects" to render(PcControlPaths.PROJECTS, emptyMap(), snapshot),
        "runtimes" to render(PcControlPaths.RUNTIME, emptyMap(), snapshot),
        "processes" to render(PcControlPaths.PROCESSES, emptyMap(), snapshot),
        "storage" to render(PcControlPaths.STORAGE, emptyMap(), snapshot),
        "network" to render(PcControlPaths.NETWORK, emptyMap(), snapshot),
        "logs" to render(PcControlPaths.LOGS, mapOf("limit" to "40"), snapshot),
        "events" to render(PcControlPaths.EVENTS, mapOf("limit" to "30"), snapshot),
        "database" to render(PcControlPaths.DATABASE, emptyMap(), snapshot),
        "device" to render(PcControlPaths.DEVICES, emptyMap(), snapshot),
        "settings" to render(PcControlPaths.SETTINGS, emptyMap(), snapshot),
    )

    fun render(
        path: String,
        query: Map<String, String>,
        snapshot: PcControlSnapshot,
        capabilities: Set<String> = PcControlTransportCapability.ALL.toSet(),
        currentClientId: String? = null,
    ): String = when (path) {
        PcControlPaths.STATUS -> status(snapshot, capabilities)
        PcControlPaths.OVERVIEW -> overview(snapshot, capabilities)
        PcControlPaths.PROJECTS -> projects(snapshot)
        PcControlPaths.RUNTIME -> runtime(snapshot)
        PcControlPaths.PROCESSES -> processes(snapshot)
        PcControlPaths.STORAGE -> storage(snapshot)
        PcControlPaths.NETWORK -> network(snapshot)
        PcControlPaths.LOGS -> logs(snapshot, query["limit"]?.toIntOrNull(), query["source"])
        PcControlPaths.EVENTS -> events(snapshot, query["limit"]?.toIntOrNull())
        PcControlPaths.DATABASE -> database(snapshot)
        PcControlPaths.DEVICES -> devices(snapshot, currentClientId)
        PcControlPaths.SETTINGS -> settings(snapshot)
        else -> throw PcControlFormatException("Unsupported endpoint.")
    }

    private fun status(snapshot: PcControlSnapshot, capabilities: Set<String>): String {
        val granted = PcControlTransportCapability.ALL.filter { it in capabilities }
        val overview = snapshot.overview
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "kind" to PcControlJson.string("linkora-status"),
            "hostRole" to PcControlJson.string("android-phone"),
            "projectCount" to PcControlJson.num(snapshot.projects.items.size.toLong()),
            "runtimeCount" to PcControlJson.num(snapshot.runtimes.size.toLong()),
            "capabilities" to PcControlJson.array(granted.map(PcControlJson::string)),
            "deviceModel" to PcControlJson.nullable(overview?.deviceModel?.let { PcControlRedaction.message(it, 64) }),
            "androidVersion" to PcControlJson.nullable(overview?.androidVersion?.let { PcControlRedaction.message(it, 48) }),
            "appVersion" to PcControlJson.nullable(overview?.appVersion?.let { PcControlRedaction.message(it, 32) }),
            "activeProject" to PcControlJson.string(PcControlRedaction.message(snapshot.projects.active, 32)),
            "activeServerRunning" to PcControlJson.bool(overview?.activeServerRunning ?: false),
            "tunnelState" to PcControlJson.string(PcControlRedaction.message(overview?.tunnelState ?: "stopped", 24)),
        )
    }

    private fun overview(snapshot: PcControlSnapshot, capabilities: Set<String>): String {
        val ov = snapshot.overview
        val granted = PcControlTransportCapability.ALL.filter { it in capabilities }
        return if (ov == null) {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "hostRole" to PcControlJson.string("android-phone"),
                "available" to PcControlJson.bool(false),
                "capabilities" to PcControlJson.array(granted.map(PcControlJson::string)),
                "nonRootScope" to PcControlJson.string(PcControlSnapshot.DEFAULT_PROCESS_SCOPE_NOTE),
            )
        } else {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "hostRole" to PcControlJson.string("android-phone"),
                "available" to PcControlJson.bool(true),
                "deviceModel" to PcControlJson.string(PcControlRedaction.message(ov.deviceModel, 80)),
                "manufacturer" to PcControlJson.string(PcControlRedaction.message(ov.manufacturer, 48)),
                "androidVersion" to PcControlJson.string(PcControlRedaction.message(ov.androidVersion, 48)),
                "sdkInt" to PcControlJson.num(ov.sdkInt.toLong()),
                "abis" to PcControlJson.array(ov.abis.take(8).map { PcControlJson.string(PcControlRedaction.message(it, 24)) }),
                "appVersion" to PcControlJson.string(PcControlRedaction.message(ov.appVersion, 32)),
                "appVersionCode" to PcControlJson.num(ov.appVersionCode),
                "appUptimeSeconds" to PcControlJson.num(ov.appUptimeSeconds),
                "ramTotalBytes" to PcControlJson.nullableNum(ov.ramTotalBytes),
                "ramAvailableBytes" to PcControlJson.nullableNum(ov.ramAvailableBytes),
                "ramLowMemory" to PcControlJson.nullableBool(ov.ramLowMemory),
                "storageTotalBytes" to PcControlJson.nullableNum(ov.storageTotalBytes),
                "storageAvailableBytes" to PcControlJson.nullableNum(ov.storageAvailableBytes),
                "batteryPercent" to PcControlJson.nullableNum(ov.batteryPercent?.toLong()),
                "batteryCharging" to PcControlJson.nullableBool(ov.batteryCharging),
                "batteryTemperatureC" to (ov.batteryTemperatureC?.let { PcControlJson.string("%.1f".format(java.util.Locale.US, it)) } ?: "null"),
                "thermalStatus" to PcControlJson.nullable(ov.thermalStatus?.let { PcControlRedaction.message(it, 24) }),
                "activeProjectName" to PcControlJson.string(PcControlRedaction.message(ov.activeProjectName, 80)),
                "activeProjectKind" to PcControlJson.string(PcControlRedaction.message(ov.activeProjectKind, 24)),
                "activeServerRunning" to PcControlJson.bool(ov.activeServerRunning),
                "hostingAccess" to PcControlJson.string(PcControlRedaction.message(ov.hostingAccess, 24)),
                "localNetworkUrl" to PcControlJson.nullable(ov.localNetworkUrl?.let { PcControlRedaction.message(it, 96) }),
                "tunnelState" to PcControlJson.string(PcControlRedaction.message(ov.tunnelState, 24)),
                "tunnelHostname" to PcControlJson.nullable(ov.tunnelHostname?.let { PcControlRedaction.message(it, 96) }),
                "pairedClientsCount" to PcControlJson.num(ov.pairedClientsCount.toLong()),
                "capabilities" to PcControlJson.array(granted.map(PcControlJson::string)),
                "nonRootScope" to PcControlJson.string(PcControlRedaction.message(ov.nonRootScope, 200)),
            )
        }
    }

    private fun projects(snapshot: PcControlSnapshot): String {
        val items = snapshot.projects.items
            .take(PcControlTransport.MAX_PROJECTS)
            .map { project ->
                PcControlJson.obj(
                    "name" to PcControlJson.string(PcControlRedaction.message(project.name, 80)),
                    "kind" to PcControlJson.string(project.kind),
                    "location" to PcControlJson.string(PcControlRedaction.message(project.visibleLocation, 120)),
                    "entryPoint" to PcControlJson.nullable(project.entryPoint?.let { PcControlRedaction.message(it, 120) }),
                    "fileCount" to PcControlJson.num(project.fileCount.toLong()),
                    "files" to PcControlJson.array(
                        project.files.take(PcControlTransport.MAX_PROJECT_FILES).map {
                            PcControlJson.string(PcControlRedaction.message(it, 80))
                        },
                    ),
                    "localUrl" to PcControlJson.nullable(project.localUrl),
                    "starter" to PcControlJson.bool(project.isStarter),
                    "launchCommand" to PcControlJson.nullable(project.launchCommand?.let { PcControlRedaction.message(it, 120) }),
                    "availableCommands" to PcControlJson.array(
                        project.availableCommands.take(12).map { PcControlJson.string(PcControlRedaction.message(it, 96)) },
                    ),
                    "hasDependencies" to PcControlJson.bool(project.hasDependencies),
                    "sqliteDrivers" to PcControlJson.array(
                        project.sqliteDrivers.take(8).map { PcControlJson.string(PcControlRedaction.message(it, 48)) },
                    ),
                    "runtimeReady" to PcControlJson.bool(project.runtimeReady),
                    "running" to PcControlJson.bool(project.running),
                    "uptimeSeconds" to PcControlJson.nullableNum(project.uptimeSeconds),
                    "memoryMb" to PcControlJson.nullableNum(project.memoryMb),
                    "storageBytes" to PcControlJson.nullableNum(project.storageBytes),
                    "available" to PcControlJson.bool(project.available),
                    "unavailableReason" to PcControlJson.nullable(project.unavailableReason?.let { PcControlRedaction.message(it, 140) }),
                )
            }
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "active" to PcControlJson.string(snapshot.projects.active),
            "projects" to PcControlJson.array(items),
        )
    }

    private fun runtime(snapshot: PcControlSnapshot): String {
        val items = snapshot.runtimes.map { runtime ->
            PcControlJson.obj(
                "id" to PcControlJson.string(runtime.id),
                "displayName" to PcControlJson.string(PcControlRedaction.message(runtime.displayName, 64)),
                "installState" to PcControlJson.string(PcControlRedaction.message(runtime.installState, 24)),
                "version" to PcControlJson.nullable(runtime.version?.let { PcControlRedaction.message(it, 32) }),
                "packageName" to PcControlJson.nullable(runtime.packageName?.let { PcControlRedaction.message(it, 64) }),
                "phase" to PcControlJson.string(runtime.phase),
                "message" to PcControlJson.string(PcControlRedaction.message(runtime.message)),
                "running" to PcControlJson.bool(runtime.running),
                "uptimeSeconds" to PcControlJson.nullableNum(runtime.uptimeSeconds),
                "memoryMb" to PcControlJson.nullableNum(runtime.memoryMb),
                "port" to PcControlJson.nullableNum(runtime.port?.toLong()),
                "protocol" to PcControlJson.num(runtime.protocol.toLong()),
                "capabilities" to PcControlJson.array(
                    runtime.capabilities.take(12).map { PcControlJson.string(PcControlRedaction.message(it, 48)) },
                ),
            )
        }
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "runtimes" to PcControlJson.array(items),
        )
    }

    private fun processes(snapshot: PcControlSnapshot): String {
        val items = snapshot.processes.take(PcControlTransport.MAX_PROCESSES).map { proc ->
            PcControlJson.obj(
                "pid" to PcControlJson.num(proc.pid.toLong()),
                "parentPid" to PcControlJson.nullableNum(proc.parentPid?.toLong()),
                "role" to PcControlJson.string(PcControlRedaction.message(proc.role, 32)),
                "name" to PcControlJson.string(PcControlRedaction.message(proc.name, 48)),
                "state" to PcControlJson.string(PcControlRedaction.message(proc.state, 24)),
                "threads" to PcControlJson.nullableNum(proc.threads?.toLong()),
                "rssKb" to PcControlJson.nullableNum(proc.rssKb),
                "uptimeSeconds" to PcControlJson.nullableNum(proc.uptimeSeconds),
                "command" to PcControlJson.string(PcControlRedaction.logLine(proc.command, 160)),
            )
        }
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "scopeNote" to PcControlJson.string(PcControlRedaction.message(snapshot.processesScopeNote, 200)),
            "processes" to PcControlJson.array(items),
        )
    }

    private fun storage(snapshot: PcControlSnapshot): String {
        val st = snapshot.storage
        return if (st == null) {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(false),
                "scopeNote" to PcControlJson.string("Phone storage telemetry is unavailable."),
            )
        } else {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(true),
                "volumeTotalBytes" to PcControlJson.nullableNum(st.volumeTotalBytes),
                "volumeAvailableBytes" to PcControlJson.nullableNum(st.volumeAvailableBytes),
                "volumeFreeBytes" to PcControlJson.nullableNum(st.volumeFreeBytes),
                "appPrivateBytes" to PcControlJson.nullableNum(st.appPrivateBytes),
                "nodeProjectsBytes" to PcControlJson.nullableNum(st.nodeProjectsBytes),
                "phpProjectsBytes" to PcControlJson.nullableNum(st.phpProjectsBytes),
                "mariaDbDataBytes" to PcControlJson.nullableNum(st.mariaDbDataBytes),
                "cacheBytes" to PcControlJson.nullableNum(st.cacheBytes),
                "runtimeDownloadsBytes" to PcControlJson.nullableNum(st.runtimeDownloadsBytes),
                "scopeNote" to PcControlJson.string(PcControlRedaction.message(st.scopeNote, 200)),
            )
        }
    }

    private fun network(snapshot: PcControlSnapshot): String {
        val net = snapshot.network
        return if (net == null) {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(false),
                "interfaces" to "[]",
                "ports" to "[]",
                "scopeNote" to PcControlJson.string("Phone network telemetry is unavailable."),
            )
        } else {
            val interfaces = net.interfaces.take(PcControlTransport.MAX_INTERFACES).map { iface ->
                PcControlJson.obj(
                    "name" to PcControlJson.string(PcControlRedaction.message(iface.name, 24)),
                    "ipv4" to PcControlJson.nullable(iface.ipv4?.let { PcControlRedaction.message(it, 48) }),
                    "ipv6" to PcControlJson.nullable(iface.ipv6?.let { PcControlRedaction.message(it, 64) }),
                    "siteLocal" to PcControlJson.bool(iface.siteLocal),
                    "up" to PcControlJson.bool(iface.up),
                )
            }
            val ports = net.ports.take(16).map { binding ->
                PcControlJson.obj(
                    "port" to PcControlJson.num(binding.port.toLong()),
                    "protocol" to PcControlJson.string(PcControlRedaction.message(binding.protocol, 12)),
                    "service" to PcControlJson.string(PcControlRedaction.message(binding.service, 48)),
                    "bindHost" to PcControlJson.string(PcControlRedaction.message(binding.bindHost, 48)),
                    "listening" to PcControlJson.bool(binding.listening),
                    "scope" to PcControlJson.string(PcControlRedaction.message(binding.scope, 32)),
                )
            }
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(true),
                "hostingAccess" to PcControlJson.string(PcControlRedaction.message(net.hostingAccess, 24)),
                "bindHost" to PcControlJson.string(PcControlRedaction.message(net.bindHost, 32)),
                "localNetworkUrl" to PcControlJson.nullable(net.localNetworkUrl?.let { PcControlRedaction.message(it, 96) }),
                "activeTransport" to PcControlJson.string(PcControlRedaction.message(net.activeTransport, 32)),
                "interfaces" to PcControlJson.array(interfaces),
                "ports" to PcControlJson.array(ports),
                "tunnelState" to PcControlJson.string(PcControlRedaction.message(net.tunnelState, 24)),
                "tunnelHostname" to PcControlJson.nullable(net.tunnelHostname?.let { PcControlRedaction.message(it, 96) }),
                "scopeNote" to PcControlJson.string(PcControlRedaction.message(net.scopeNote, 200)),
            )
        }
    }

    private fun logs(snapshot: PcControlSnapshot, requestedLimit: Int?, sourceFilter: String?): String {
        val limit = (requestedLimit ?: 40).coerceIn(1, PcControlTransport.MAX_LOG_LINES)
        val tail = snapshot.logs
        val normalizedSource = sourceFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "all" }
        val filtered = if (normalizedSource == null) {
            tail.lines
        } else {
            tail.lines.filter { it.source.lowercase() == normalizedSource }
        }
        val selected = if (filtered.size > limit) filtered.takeLast(limit) else filtered
        val items = selected.map { line ->
            PcControlJson.obj(
                "source" to PcControlJson.string(line.source),
                "text" to PcControlJson.string(PcControlRedaction.logLine(line.text)),
                "timestampMs" to PcControlJson.nullableNum(line.timestampMs),
                "level" to PcControlJson.nullable(line.level?.let { PcControlRedaction.message(it, 16) }),
            )
        }
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "source" to PcControlJson.string(normalizedSource ?: "all"),
            "lines" to PcControlJson.array(items),
            "total" to PcControlJson.num(filtered.size.toLong()),
            "truncated" to PcControlJson.bool(tail.truncated || filtered.size > limit),
        )
    }

    private fun events(snapshot: PcControlSnapshot, requestedLimit: Int?): String {
        val limit = (requestedLimit ?: 30).coerceIn(1, PcControlTransport.MAX_EVENTS)
        val selected = snapshot.events.take(limit)
        val items = selected.map { event ->
            PcControlJson.obj(
                "type" to PcControlJson.string(PcControlRedaction.message(event.type, 40)),
                "outcome" to PcControlJson.string(PcControlRedaction.message(event.outcome, 24)),
                "subject" to PcControlJson.string(PcControlRedaction.message(event.subject, 96)),
                "atEpochMs" to PcControlJson.num(event.atEpochMs),
            )
        }
        return PcControlJson.obj(
            "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
            "events" to PcControlJson.array(items),
            "total" to PcControlJson.num(snapshot.events.size.toLong()),
        )
    }

    private fun database(snapshot: PcControlSnapshot): String = PcControlJson.obj(
        "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
        "engine" to PcControlJson.string(snapshot.database.engine),
        "version" to PcControlJson.nullable(snapshot.database.version?.let { PcControlRedaction.message(it, 24) }),
        "installState" to PcControlJson.string(PcControlRedaction.message(snapshot.database.installState, 24)),
        "phase" to PcControlJson.string(snapshot.database.phase),
        "running" to PcControlJson.bool(snapshot.database.running),
        "host" to PcControlJson.string(PcControlRedaction.message(snapshot.database.host, 32)),
        "port" to PcControlJson.nullableNum(snapshot.database.port?.toLong()),
        "databaseName" to PcControlJson.nullable(snapshot.database.databaseName?.let { PcControlRedaction.message(it, 48) }),
        "initialized" to PcControlJson.bool(snapshot.database.initialized),
        "uptimeSeconds" to PcControlJson.nullableNum(snapshot.database.uptimeSeconds),
        "memoryMb" to PcControlJson.nullableNum(snapshot.database.memoryMb),
        "tableCount" to PcControlJson.nullableNum(snapshot.database.tableCount?.toLong()),
        "message" to PcControlJson.string(PcControlRedaction.message(snapshot.database.message)),
    )

    private fun devices(snapshot: PcControlSnapshot, currentClientId: String?): String {
        val dev = snapshot.devices
        return if (dev == null) {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(false),
                "protocolVersion" to PcControlJson.num(PcControlContract.PROTOCOL_VERSION.toLong()),
                "pairedClients" to "[]",
            )
        } else {
            val effectiveCurrent = currentClientId ?: dev.currentClientId
            val clients = dev.pairedClients.take(PcControlTransport.MAX_PAIRED_CLIENTS).map { pc ->
                PcControlJson.obj(
                    "clientId" to PcControlJson.string(PcControlRedaction.message(pc.clientId, 64)),
                    "name" to PcControlJson.string(PcControlRedaction.message(pc.name, 64)),
                    "pairedAtEpochMs" to PcControlJson.num(pc.pairedAtEpochMs),
                    "lastSeenAtEpochMs" to PcControlJson.nullableNum(pc.lastSeenAtEpochMs),
                    "capabilities" to PcControlJson.array(pc.capabilities.map { PcControlJson.string(PcControlRedaction.message(it, 32)) }),
                    "isCurrent" to PcControlJson.bool(pc.isCurrent || (effectiveCurrent != null && pc.clientId == effectiveCurrent)),
                )
            }
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(true),
                "extensionInstalled" to PcControlJson.bool(dev.extensionInstalled),
                "extensionPackage" to PcControlJson.string(PcControlRedaction.message(dev.extensionPackage, 80)),
                "extensionVersion" to PcControlJson.nullable(dev.extensionVersion?.let { PcControlRedaction.message(it, 32) }),
                "extensionTrusted" to PcControlJson.bool(dev.extensionTrusted),
                "protocolVersion" to PcControlJson.num(dev.protocolVersion.toLong()),
                "listenerState" to PcControlJson.string(PcControlRedaction.message(dev.listenerState, 32)),
                "lanAddress" to PcControlJson.nullable(dev.lanAddress?.let { PcControlRedaction.message(it, 64) }),
                "lanPort" to PcControlJson.num(dev.lanPort.toLong()),
                "sessionExpiresAtEpochMs" to PcControlJson.nullableNum(dev.sessionExpiresAtEpochMs),
                "currentClientId" to PcControlJson.nullable(effectiveCurrent?.let { PcControlRedaction.message(it, 64) }),
                "pairedClients" to PcControlJson.array(clients),
            )
        }
    }

    private fun settings(snapshot: PcControlSnapshot): String {
        val s = snapshot.settings
        return if (s == null) {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(false),
            )
        } else {
            PcControlJson.obj(
                "generatedAt" to PcControlJson.num(snapshot.generatedAtEpochMs),
                "available" to PcControlJson.bool(true),
                "appMode" to PcControlJson.string(PcControlRedaction.message(s.appMode, 32)),
                "hostingAccess" to PcControlJson.string(PcControlRedaction.message(s.hostingAccess, 24)),
                "bindHost" to PcControlJson.string(PcControlRedaction.message(s.bindHost, 32)),
                "localPort" to PcControlJson.num(s.localPort.toLong()),
                "activeProjectKind" to PcControlJson.string(PcControlRedaction.message(s.activeProjectKind, 24)),
                "launchCommand" to PcControlJson.nullable(s.launchCommand?.let { PcControlRedaction.message(it, 120) }),
                "appVersion" to PcControlJson.string(PcControlRedaction.message(s.appVersion, 32)),
                "protocolVersion" to PcControlJson.num(s.protocolVersion.toLong()),
                "sessionDurationMinutes" to PcControlJson.num(s.sessionDurationMinutes.toLong()),
                "extensionInstalled" to PcControlJson.bool(s.extensionInstalled),
            )
        }
    }
}
