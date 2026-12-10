package top.linkora.mobile.pccontrol

import android.content.Context
import android.os.Build
import top.linkora.mobile.BuildConfig
import top.linkora.mobile.connector.TunnelConnectorState
import top.linkora.mobile.connector.TunnelConnectorStatus
import top.linkora.mobile.mariadb.MariaDbBinary
import top.linkora.mobile.mariadb.MariaDbCredentialStore
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeStatus
import top.linkora.mobile.node.NodeBinary
import top.linkora.mobile.node.NodeRuntimePhase
import top.linkora.mobile.node.NodeRuntimeStatus
import top.linkora.mobile.php.PhpBinary
import top.linkora.mobile.php.PhpRuntimePhase
import top.linkora.mobile.php.PhpRuntimeStatus
import top.linkora.mobile.project.InspectedProjectWorkspace
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectServerService
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks
import top.linkora.mobile.settings.AppMode
import top.linkora.mobile.settings.AppModeSettings
import top.linkora.mobile.settings.HostingSettings
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.transport.PcControlDatabase
import top.linkora.pccontrol.contract.transport.PcControlDeviceInfo
import top.linkora.pccontrol.contract.transport.PcControlLogLine
import top.linkora.pccontrol.contract.transport.PcControlLogTail
import top.linkora.pccontrol.contract.transport.PcControlOverview
import top.linkora.pccontrol.contract.transport.PcControlPairedClientInfo
import top.linkora.pccontrol.contract.transport.PcControlPhoneSettings
import top.linkora.pccontrol.contract.transport.PcControlPortBinding
import top.linkora.pccontrol.contract.transport.PcControlProject
import top.linkora.pccontrol.contract.transport.PcControlProjects
import top.linkora.pccontrol.contract.transport.PcControlRuntime
import top.linkora.pccontrol.contract.transport.PcControlSnapshot
import top.linkora.pccontrol.contract.transport.PcControlTransport
import java.io.File

/**
 * Builds the read-only snapshot handed to a paired PC from non-mutating
 * repository inspections, runtime status flows, and bounded non-root phone
 * telemetry. Never mutates projects, starts runtimes, or exposes secrets.
 */
class PcControlReadOnlySource(
    private val context: Context,
    private val store: PcControlTransportStore = PcControlTransportStore(context),
    private val sessionStore: PcControlSessionStore = PcControlSessionStore(context),
) {
    private val appContext = context.applicationContext
    private val telemetry = PhoneTelemetryCollector(appContext)
    private val inspector = PcControlCallerInspector(appContext)
    private val v2RuntimeBridge = PcControlV2RuntimeBridge(appContext)

    fun snapshot(nowMs: Long): PcControlSnapshot {
        val node = NodeRuntimeStatus.state.value
        val php = PhpRuntimeStatus.state.value
        val database = MariaDbRuntimeStatus.state.value
        val valkey = top.linkora.mobile.valkey.ValkeyRuntimeStatus.state.value
        val nginx = top.linkora.mobile.nginx.NginxRuntimeStatus.state.value
        val staticRunning = ProjectServerService.running.value
        val tunnelState = TunnelConnectorStatus.state.value

        val nodeInspection = runCatching { RuntimePacks.inspectNode(appContext) }.getOrNull()
        val phpInspection = runCatching { RuntimePacks.inspectPhp(appContext) }.getOrNull()
        val mariaDbInspection = runCatching { RuntimePacks.inspectMariaDb(appContext) }.getOrNull()
        val sqliteInspection = runCatching { RuntimePacks.inspectSqlite(appContext) }.getOrNull()
        val valkeyInspection = runCatching { RuntimePacks.inspectValkey(appContext) }.getOrNull()
        val nginxInspection = runCatching { RuntimePacks.inspectNginx(appContext) }.getOrNull()
        val connectorInspection = runCatching { RuntimePacks.inspectConnector(appContext) }.getOrNull()

        val hostingAccess = runCatching { HostingSettings(appContext).read() }
            .getOrDefault(top.linkora.mobile.settings.HostingAccess.DeviceOnly)
        val appMode = runCatching { AppModeSettings(appContext).read() }.getOrNull()
        val workspaceManager = runCatching { ProjectWorkspaceManager(appContext) }.getOrNull()
        val activeKind = runCatching { workspaceManager?.activeKind() }
            .getOrNull() ?: ProjectKind.Static
        val inspectedWorkspaces = runCatching { workspaceManager?.inspectAllWorkspaces().orEmpty() }
            .getOrDefault(emptyList())

        val readinessByKind = mapOf(
            ProjectKind.Static to true,
            ProjectKind.Node to (nodeInspection?.state == RuntimePackState.Ready),
            ProjectKind.Php to (phpInspection?.state == RuntimePackState.Ready),
        )

        val projects = buildProjects(
            activeKind = activeKind,
            inspectedWorkspaces = inspectedWorkspaces,
            readinessByKind = readinessByKind,
            staticRunning = staticRunning,
            node = node,
            php = php,
        )

        val activeServerRunning = when (activeKind) {
            ProjectKind.Static -> staticRunning
            ProjectKind.Node -> node.isRunning
            ProjectKind.Php -> php.isRunning
        }

        val listener = store.listenerState()
        val session = sessionStore.snapshot()
        val view = PcControlListenerPresentation.present(
            reportedState = listener.state,
            reportedReason = listener.reason,
            enabled = session.enabled,
            sessionExpiresAtEpochMs = session.session?.expiresAtEpochMs,
            nowEpochMs = nowMs,
        )

        val storage = telemetry.storage()
        val nginxSettings = runCatching {
            top.linkora.mobile.nginx.NginxConfigStore.loadSettings(appContext)
        }.getOrDefault(top.linkora.mobile.nginx.NginxSettings())
        val network = telemetry.network(
            hostingAccess = hostingAccess,
            activeKind = activeKind,
            projectOriginRunning = activeServerRunning,
            mariaDbRunning = database.isRunning,
            listenerState = view.state,
            listenerAddress = listener.address,
            tunnelState = tunnelState,
            valkeyInstalled = valkeyInspection?.state == RuntimePackState.Ready,
            valkeyRunning = valkey.isRunning,
            nginxInstalled = nginxInspection?.state == RuntimePackState.Ready,
            nginxRunning = nginx.isRunning,
            nginxPort = nginxSettings.listenPort,
            nginxBindHost = nginxSettings.bindHost,
            nginxLan = nginxSettings.lanAccess,
        )
        val memory = telemetry.memory()
        val battery = telemetry.battery()
        val processes = telemetry.linkoraProcesses()
        val pairedClients = store.pairedClients()
        val extensionPkg = telemetry.extensionPackageInfo()
        val extensionTrusted = extensionPkg != null && runCatching { inspector.isTrustedExtension() }
            .getOrDefault(false)

        val activeProject = projects.items.firstOrNull { it.kind == activeKind.id }
            ?: projects.items.firstOrNull()

        val overview = PcControlOverview(
            deviceModel = telemetry.deviceModel(),
            manufacturer = telemetry.manufacturer(),
            androidVersion = telemetry.androidVersion(),
            sdkInt = Build.VERSION.SDK_INT,
            abis = telemetry.supportedAbis(),
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE.toLong(),
            appUptimeSeconds = telemetry.appUptimeSeconds(),
            ramTotalBytes = memory.totalBytes,
            ramAvailableBytes = memory.availableBytes,
            ramLowMemory = memory.lowMemory,
            storageTotalBytes = storage?.volumeTotalBytes,
            storageAvailableBytes = storage?.volumeAvailableBytes,
            batteryPercent = battery.percent,
            batteryCharging = battery.charging,
            batteryTemperatureC = battery.temperatureC,
            thermalStatus = telemetry.thermalStatus(),
            activeProjectName = activeProject?.name ?: activeKind.id,
            activeProjectKind = activeKind.id,
            activeServerRunning = activeServerRunning,
            hostingAccess = hostingAccess.id,
            localNetworkUrl = network.localNetworkUrl,
            tunnelState = network.tunnelState,
            tunnelHostname = network.tunnelHostname,
            pairedClientsCount = pairedClients.size,
            nonRootScope = PcControlSnapshot.DEFAULT_PROCESS_SCOPE_NOTE,
        )

        val runtimes = listOf(
            PcControlRuntime(
                id = "static",
                displayName = "Static HTTP Server",
                installState = "built_in",
                version = BuildConfig.VERSION_NAME,
                packageName = appContext.packageName,
                phase = if (staticRunning) "Running" else "Stopped",
                message = if (staticRunning) {
                    "Serving active static project on port ${ProjectWorkspaceManager.LOCAL_PORT}."
                } else {
                    "Built-in static web server is stopped."
                },
                running = staticRunning,
                uptimeSeconds = ProjectServerService.uptimeSeconds(),
                memoryMb = null,
                port = if (activeKind == ProjectKind.Static && staticRunning) ProjectWorkspaceManager.LOCAL_PORT else null,
            ),
            buildPackRuntime(
                id = "node",
                displayName = "Node.js",
                defaultVersion = NodeBinary.VERSION,
                inspection = nodeInspection,
                idlePhase = node.phase == NodeRuntimePhase.Idle,
                runtimePhase = node.phase.name,
                runtimeMessage = node.message,
                running = node.isRunning,
                uptimeSeconds = node.uptimeSeconds,
                memoryMb = node.memoryMb,
                port = if (activeKind == ProjectKind.Node && node.isRunning) ProjectWorkspaceManager.LOCAL_PORT else null,
            ),
            buildPackRuntime(
                id = "php",
                displayName = "PHP",
                defaultVersion = PhpBinary.VERSION,
                inspection = phpInspection,
                idlePhase = php.phase == PhpRuntimePhase.Idle,
                runtimePhase = php.phase.name,
                runtimeMessage = php.message,
                running = php.isRunning,
                uptimeSeconds = php.uptimeSeconds,
                memoryMb = php.memoryMb,
                port = if (activeKind == ProjectKind.Php && php.isRunning) ProjectWorkspaceManager.LOCAL_PORT else null,
            ),
            buildPackRuntime(
                id = "database",
                displayName = "MariaDB",
                defaultVersion = MariaDbBinary.VERSION,
                inspection = mariaDbInspection,
                idlePhase = database.phase == MariaDbRuntimePhase.Idle,
                runtimePhase = database.phase.name,
                runtimeMessage = database.message,
                running = database.isRunning,
                uptimeSeconds = database.uptimeSeconds,
                memoryMb = database.memoryMb,
                port = if (database.isRunning) MariaDbCredentialStore.PORT else null,
            ),
            buildPackRuntime(
                id = "sqlite",
                displayName = "SQLite",
                defaultVersion = RuntimePacks.Sqlite.runtimeVersion,
                inspection = sqliteInspection,
                idlePhase = true,
                runtimePhase = if (sqliteInspection?.state == RuntimePackState.Ready) "Ready" else "Missing",
                runtimeMessage = sqliteInspection?.message ?: "SQLite is not installed.",
                running = false,
                uptimeSeconds = null,
                memoryMb = null,
                port = null,
            ),
            buildPackRuntime(
                id = "valkey",
                displayName = "Valkey",
                defaultVersion = top.linkora.mobile.valkey.ValkeyBinary.VERSION,
                inspection = valkeyInspection,
                idlePhase = valkey.phase == top.linkora.mobile.valkey.ValkeyRuntimePhase.Idle,
                runtimePhase = valkey.phase.name,
                runtimeMessage = valkey.message,
                running = valkey.isRunning,
                uptimeSeconds = valkey.uptimeSeconds,
                memoryMb = valkey.memoryMb,
                port = if (valkey.isRunning) top.linkora.mobile.valkey.ValkeyCredentialStore.PORT else null,
            ),
            buildPackRuntime(
                id = "nginx",
                displayName = "Nginx",
                defaultVersion = top.linkora.mobile.nginx.NginxBinary.VERSION,
                inspection = nginxInspection,
                idlePhase = nginx.phase == top.linkora.mobile.nginx.NginxRuntimePhase.Idle,
                runtimePhase = nginx.phase.name,
                runtimeMessage = nginx.message,
                running = nginx.isRunning,
                uptimeSeconds = nginx.uptimeSeconds,
                memoryMb = nginx.memoryMb,
                port = if (nginx.isRunning) nginxSettings.listenPort else null,
            ),
            buildPackRuntime(
                id = "connector",
                displayName = "Cloudflare Connector",
                defaultVersion = connectorInspection?.spec?.runtimeVersion,
                inspection = connectorInspection,
                idlePhase = tunnelState is TunnelConnectorState.Stopped,
                runtimePhase = when (tunnelState) {
                    is TunnelConnectorState.Stopped -> "Idle"
                    is TunnelConnectorState.Starting -> "Starting"
                    is TunnelConnectorState.Running -> "Running"
                    is TunnelConnectorState.Reconnecting -> "Reconnecting"
                    is TunnelConnectorState.Error -> "Error"
                },
                runtimeMessage = when (tunnelState) {
                    is TunnelConnectorState.Stopped -> "Tunnel connector is idle."
                    is TunnelConnectorState.Starting -> "Starting tunnel for ${tunnelState.hostname}..."
                    is TunnelConnectorState.Running -> "Connected to ${tunnelState.hostname}."
                    is TunnelConnectorState.Reconnecting ->
                        "Reconnecting to ${tunnelState.hostname} (attempt ${tunnelState.attempt})..."
                    is TunnelConnectorState.Error -> tunnelState.message
                },
                running = tunnelState is TunnelConnectorState.Running,
                uptimeSeconds = TunnelConnectorStatus.uptimeSeconds(),
                memoryMb = processes.firstOrNull { it.role == "tunnel-connector" }
                    ?.rssKb?.let { it / 1024L },
                port = null,
            ),
        ) + runCatching { v2RuntimeBridge.discoverRuntimeStatuses() }.getOrDefault(emptyList())

        val modularManager = top.linkora.mobile.platform.GenericRuntimeHolder.get(appContext).apply {
            refreshDiscovery()
        }
        val modularInstances = modularManager.runtimes.value.values.toList()
        val modularRuntimes = modularInstances.map { inst ->
            val desc = inst.runtime.descriptor
            val st = inst.status
            val isRunning = st.state == top.linkora.module.contract.GenericRuntimeState.Running ||
                st.state == top.linkora.module.contract.GenericRuntimeState.Starting
            PcControlRuntime(
                id = desc.id,
                displayName = desc.name,
                installState = "installed",
                version = desc.version,
                packageName = inst.runtime.packageName,
                phase = st.state.wireValue.replaceFirstChar { it.uppercase() },
                message = st.message.ifBlank { desc.summary ?: "${desc.name} ${desc.version} (Modular v3)" },
                running = isRunning,
                uptimeSeconds = st.uptimeMs?.let { it / 1_000L },
                memoryMb = st.memoryMb?.toLong(),
                port = st.port,
                protocol = 3,
                capabilities = desc.provides,
            )
        }

        val runtimesWithModular = runtimes + modularRuntimes

        val logs = buildList {
            ProjectServerService.logs.value.forEach { add(PcControlLogLine("static", it)) }
            node.logs.forEach { add(PcControlLogLine("node", it)) }
            php.logs.forEach { add(PcControlLogLine("php", it)) }
            database.logs.forEach { add(PcControlLogLine("database", it)) }
            valkey.logs.forEach { add(PcControlLogLine("valkey", it)) }
            nginx.logs.forEach { add(PcControlLogLine("nginx", it)) }
            TunnelConnectorStatus.logs.value.forEach { add(PcControlLogLine("connector", it)) }
            modularInstances.forEach { inst ->
                val src = inst.runtime.descriptor.id
                inst.logs.takeLast(80).forEach { line -> add(PcControlLogLine(src, line)) }
            }
        }
        val boundedLogs = logs.takeLast(PcControlTransport.MAX_LOG_LINES * 2)

        val extraModularPorts = modularInstances.mapNotNull { inst ->
            val port = inst.status.port ?: return@mapNotNull null
            val isRunning = inst.status.state == top.linkora.module.contract.GenericRuntimeState.Running
            if (!isRunning) return@mapNotNull null
            val bindHost = inst.status.bindHost ?: "127.0.0.1"
            PcControlPortBinding(
                port = port,
                protocol = "TCP/HTTP",
                service = inst.runtime.descriptor.id,
                bindHost = bindHost,
                listening = true,
                scope = if (bindHost == "0.0.0.0") "lan" else "loopback",
            )
        }
        val networkWithModular = network.copy(ports = network.ports + extraModularPorts)

        val dbInitialized = File(
            appContext.filesDir,
            "mariadb/.database-${MariaDbBinary.VERSION}-ready",
        ).isFile

        val databaseInfo = PcControlDatabase(
            engine = "MariaDB",
            phase = if (database.phase == MariaDbRuntimePhase.Idle && mariaDbInspection?.state != RuntimePackState.Ready) {
                mariaDbInspection?.state?.name ?: "Missing"
            } else {
                database.phase.name
            },
            running = database.isRunning,
            port = if (database.isRunning) MariaDbCredentialStore.PORT else null,
            message = if (database.phase == MariaDbRuntimePhase.Idle && mariaDbInspection != null && mariaDbInspection.state != RuntimePackState.Ready) {
                mariaDbInspection.message
            } else {
                database.message
            },
            version = MariaDbBinary.VERSION,
            installState = installStateOf(mariaDbInspection),
            host = MariaDbCredentialStore.HOST,
            databaseName = MariaDbCredentialStore.DATABASE,
            initialized = dbInitialized,
            uptimeSeconds = database.uptimeSeconds,
            memoryMb = database.memoryMb,
            tableCount = null,
        )

        val devices = PcControlDeviceInfo(
            extensionInstalled = extensionPkg != null,
            extensionPackage = BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
            extensionVersion = extensionPkg?.versionName,
            extensionTrusted = extensionTrusted,
            protocolVersion = PcControlContract.PROTOCOL_VERSION,
            listenerState = view.state,
            lanAddress = listener.address.ifBlank { null }.takeIf { view.state == "listening" },
            lanPort = PcControlTransport.DEFAULT_PORT,
            sessionExpiresAtEpochMs = session.session?.expiresAtEpochMs,
            pairedClients = pairedClients.map { client ->
                PcControlPairedClientInfo(
                    clientId = client.clientId,
                    name = client.name,
                    pairedAtEpochMs = client.pairedAtEpochMs,
                    lastSeenAtEpochMs = client.lastSeenAtEpochMs,
                    capabilities = client.capabilities.sorted(),
                    isCurrent = false,
                )
            },
            currentClientId = null,
        )

        val settings = PcControlPhoneSettings(
            appMode = appMode?.id ?: AppMode.LinkoraManaged.id,
            hostingAccess = hostingAccess.id,
            bindHost = hostingAccess.bindHost,
            localPort = ProjectWorkspaceManager.LOCAL_PORT,
            activeProjectKind = activeKind.id,
            launchCommand = activeProject?.launchCommand,
            appVersion = BuildConfig.VERSION_NAME,
            protocolVersion = PcControlContract.PROTOCOL_VERSION,
            sessionDurationMinutes = PcControlSessionStore.SESSION_DURATION_MINUTES,
            extensionInstalled = extensionPkg != null,
        )

        return PcControlSnapshot(
            generatedAtEpochMs = nowMs,
            projects = projects,
            runtimes = runtimesWithModular,
            logs = PcControlLogTail(boundedLogs, boundedLogs.size, boundedLogs.size < logs.size),
            database = databaseInfo,
            overview = overview,
            processes = processes,
            processesScopeNote = PcControlSnapshot.DEFAULT_PROCESS_SCOPE_NOTE,
            storage = storage,
            network = networkWithModular,
            events = store.recentAudit(PcControlTransport.MAX_EVENTS),
            devices = devices,
            settings = settings,
        )
    }

    private fun buildProjects(
        activeKind: ProjectKind,
        inspectedWorkspaces: List<InspectedProjectWorkspace>,
        readinessByKind: Map<ProjectKind, Boolean>,
        staticRunning: Boolean,
        node: top.linkora.mobile.node.NodeRuntimeState,
        php: top.linkora.mobile.php.PhpRuntimeState,
    ): PcControlProjects {
        val items = inspectedWorkspaces.map { item ->
            val workspace = item.workspace
            val running = when (workspace.kind) {
                ProjectKind.Static -> item.isActive && staticRunning
                ProjectKind.Node -> item.isActive && node.isRunning
                ProjectKind.Php -> item.isActive && php.isRunning
            }
            val uptimeSeconds = when (workspace.kind) {
                ProjectKind.Static -> if (running) ProjectServerService.uptimeSeconds() else null
                ProjectKind.Node -> if (running) node.uptimeSeconds else null
                ProjectKind.Php -> if (running) php.uptimeSeconds else null
            }
            val memoryMb = when (workspace.kind) {
                ProjectKind.Static -> null
                ProjectKind.Node -> if (running) node.memoryMb else null
                ProjectKind.Php -> if (running) php.memoryMb else null
            }
            PcControlProject(
                name = workspace.name,
                kind = workspace.kind.id,
                visibleLocation = workspace.visibleLocation,
                entryPoint = workspace.entryPoint,
                fileCount = workspace.files.size,
                files = workspace.files.take(PcControlTransport.MAX_PROJECT_FILES),
                localUrl = workspace.localUrl,
                isStarter = workspace.isStarter,
                launchCommand = workspace.launchCommand,
                availableCommands = workspace.availableCommands,
                hasDependencies = workspace.hasDependencies,
                sqliteDrivers = workspace.sqliteCompatibilityDrivers,
                runtimeReady = readinessByKind[workspace.kind] == true,
                running = running,
                uptimeSeconds = uptimeSeconds,
                memoryMb = memoryMb,
                storageBytes = item.storageBytes,
                available = item.available,
                unavailableReason = item.unavailableReason,
            )
        }
        return PcControlProjects(active = activeKind.id, items = items)
    }

    private fun buildPackRuntime(
        id: String,
        displayName: String,
        defaultVersion: String?,
        inspection: RuntimePackInspection?,
        idlePhase: Boolean,
        runtimePhase: String,
        runtimeMessage: String,
        running: Boolean,
        uptimeSeconds: Long?,
        memoryMb: Long?,
        port: Int?,
    ): PcControlRuntime {
        val installed = inspection?.state == RuntimePackState.Ready
        val phase = if (idlePhase && !installed && inspection != null) {
            inspection.state.name
        } else {
            runtimePhase
        }
        val message = if (idlePhase && !installed && inspection != null) {
            inspection.message
        } else {
            runtimeMessage
        }
        return PcControlRuntime(
            id = id,
            displayName = displayName,
            installState = installStateOf(inspection),
            version = inspection?.spec?.runtimeVersion ?: defaultVersion,
            packageName = inspection?.spec?.packageName,
            phase = phase,
            message = message,
            running = running,
            uptimeSeconds = uptimeSeconds,
            memoryMb = memoryMb,
            port = port,
        )
    }

    private fun installStateOf(inspection: RuntimePackInspection?): String = when (inspection?.state) {
        RuntimePackState.Ready -> "installed"
        RuntimePackState.Missing -> "not_installed"
        RuntimePackState.Incompatible -> "incompatible"
        RuntimePackState.Invalid -> "invalid"
        RuntimePackState.Checking -> "checking"
        null -> "unknown"
    }
}
