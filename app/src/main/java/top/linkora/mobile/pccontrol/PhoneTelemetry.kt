package top.linkora.mobile.pccontrol

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import top.linkora.mobile.BuildConfig
import top.linkora.mobile.connector.TunnelConnectorState
import top.linkora.mobile.mariadb.MariaDbCredentialStore
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.settings.HostingAccess
import top.linkora.pccontrol.contract.transport.PcControlNetwork
import top.linkora.pccontrol.contract.transport.PcControlNetworkInterface
import top.linkora.pccontrol.contract.transport.PcControlPortBinding
import top.linkora.pccontrol.contract.transport.PcControlProcess
import top.linkora.pccontrol.contract.transport.PcControlRedaction
import top.linkora.pccontrol.contract.transport.PcControlStorage
import top.linkora.pccontrol.contract.transport.PcControlTransport
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.nio.file.Files
import java.util.ArrayDeque

/** Pure /proc file parsers kept free of Android APIs for direct JVM unit tests. */
object PhoneProcParser {
    data class ProcStatus(
        val pid: Int,
        val parentPid: Int?,
        val name: String,
        val state: String,
        val threads: Int?,
        val rssKb: Long?,
    )

    fun parseStatus(text: String): ProcStatus? {
        if (text.isBlank()) return null
        val fields = linkedMapOf<String, String>()
        text.lineSequence().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                fields[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        val pid = fields["Pid"]?.toIntOrNull() ?: return null
        val name = fields["Name"].orEmpty().ifBlank { "process" }
        val rawState = fields["State"].orEmpty()
        val state = rawState.substringAfter('(', rawState).substringBefore(')').trim()
            .ifBlank { rawState.take(16).ifBlank { "unknown" } }
        val ppid = fields["PPid"]?.toIntOrNull()
        val threads = fields["Threads"]?.toIntOrNull()
        val rssKb = fields["VmRSS"]
            ?.substringBefore("kB")
            ?.trim()
            ?.toLongOrNull()
        return ProcStatus(
            pid = pid,
            parentPid = ppid,
            name = name,
            state = state,
            threads = threads,
            rssKb = rssKb,
        )
    }

    fun parseStatStartTicks(statText: String): Long? {
        val afterComm = statText.substringAfterLast(") ", missingDelimiterValue = "")
        if (afterComm.isEmpty()) return null
        val parts = afterComm.trim().split(Regex("\\s+"))
        // Field 3 in /proc/<pid>/stat is index 0 here; field 22 (starttime) is index 19.
        return parts.getOrNull(19)?.toLongOrNull()
    }

    fun uptimeSecondsFromTicks(
        startTicks: Long?,
        systemUptimeSeconds: Long,
        clockTicksPerSecond: Long = 100L,
    ): Long? {
        if (startTicks == null || startTicks < 0L || clockTicksPerSecond <= 0L) return null
        val startedAtSeconds = startTicks / clockTicksPerSecond
        return (systemUptimeSeconds - startedAtSeconds).coerceAtLeast(0L)
    }

    fun parseChildrenPids(childrenText: String): List<Int> =
        childrenText.trim()
            .split(Regex("\\s+"))
            .mapNotNull { token -> token.toIntOrNull()?.takeIf { it > 0 } }
            .distinct()

    fun normalizeCmdline(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return ""
        val joined = String(rawBytes, Charsets.UTF_8)
            .split('\u0000')
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        return PcControlRedaction.logLine(joined, 160)
    }

    fun classifyRole(pid: Int, myPid: Int, name: String, command: String): String {
        if (pid == myPid) return "linkora-app"
        val lowerCmd = command.lowercase()
        val lowerName = name.lowercase()
        return when {
            "mariadbd" in lowerCmd || "mysqld" in lowerCmd || lowerName.startsWith("mariadb") -> "mariadb"
            "valkey" in lowerCmd || lowerName.startsWith("valkey") -> "valkey"
            "nginx" in lowerCmd || lowerName.startsWith("nginx") -> "nginx"
            "cloudflared" in lowerCmd || lowerName.startsWith("cloudflare") -> "tunnel-connector"
            lowerName == "node" || Regex("(^|/|\\s)node(\\s|$)").containsMatchIn(lowerCmd) -> "node-runtime"
            lowerName.startsWith("php") || Regex("(^|/|\\s)php(\\s|$)").containsMatchIn(lowerCmd) -> "php-runtime"
            else -> "linkora-child"
        }
    }
}

data class PhoneMemoryTelemetry(
    val totalBytes: Long?,
    val availableBytes: Long?,
    val lowMemory: Boolean?,
)

data class PhoneBatteryTelemetry(
    val percent: Int?,
    val charging: Boolean?,
    val temperatureC: Double?,
)

/**
 * Collects truthful non-root phone metrics strictly bounded to Linkora's Android
 * sandbox and public device APIs. Unavailable values stay null.
 */
class PhoneTelemetryCollector(private val context: Context) {
    private val appContext = context.applicationContext

    fun deviceModel(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.isEmpty() -> manufacturer.ifEmpty { "Android device" }
            manufacturer.isEmpty() -> model
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    fun manufacturer(): String = Build.MANUFACTURER.orEmpty().ifBlank { "Android" }

    fun androidVersion(): String = "Android ${Build.VERSION.RELEASE.orEmpty().ifBlank { Build.VERSION.SDK_INT.toString() }}"

    fun supportedAbis(): List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()

    fun appUptimeSeconds(): Long = runCatching {
        val elapsedNow = SystemClock.elapsedRealtime()
        val startedAt = Process.getStartElapsedRealtime()
        ((elapsedNow - startedAt) / 1_000L).coerceAtLeast(0L)
    }.getOrDefault(0L)

    fun memory(): PhoneMemoryTelemetry = runCatching {
        val manager = appContext.getSystemService(ActivityManager::class.java)
            ?: return PhoneMemoryTelemetry(null, null, null)
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        PhoneMemoryTelemetry(
            totalBytes = info.totalMem.takeIf { it > 0L },
            availableBytes = info.availMem.takeIf { it >= 0L },
            lowMemory = info.lowMemory,
        )
    }.getOrDefault(PhoneMemoryTelemetry(null, null, null))

    fun battery(): PhoneBatteryTelemetry = runCatching {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return PhoneBatteryTelemetry(null, null, null)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL,
            -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            -> false
            else -> null
        }
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempC = if (tempTenths > 0 && tempTenths != Int.MIN_VALUE) tempTenths / 10.0 else null
        PhoneBatteryTelemetry(percent, charging, tempC)
    }.getOrDefault(PhoneBatteryTelemetry(null, null, null))

    fun thermalStatus(): String? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching null
        val power = appContext.getSystemService(PowerManager::class.java) ?: return@runCatching null
        when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "none"
            PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
            else -> "unknown"
        }
    }.getOrNull()

    fun storage(): PcControlStorage? = runCatching {
        val filesRoot = appContext.filesDir
        val statFs = StatFs(filesRoot.absolutePath)
        val downloadsDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, "runtime-packs") }
        PcControlStorage(
            volumeTotalBytes = statFs.totalBytes,
            volumeAvailableBytes = statFs.availableBytes,
            volumeFreeBytes = statFs.freeBytes,
            appPrivateBytes = directorySizeBytes(filesRoot),
            nodeProjectsBytes = File(filesRoot, "node").takeIf(File::exists)?.let(::directorySizeBytes) ?: 0L,
            phpProjectsBytes = File(filesRoot, "php").takeIf(File::exists)?.let(::directorySizeBytes) ?: 0L,
            mariaDbDataBytes = File(filesRoot, "mariadb").takeIf(File::exists)?.let(::directorySizeBytes) ?: 0L,
            cacheBytes = directorySizeBytes(appContext.cacheDir),
            runtimeDownloadsBytes = downloadsDir?.takeIf(File::exists)?.let(::directorySizeBytes) ?: 0L,
            scopeNote = "Internal app storage via StatFs and Linkora private directories only; external shared storage usage by other apps is omitted without broad storage permissions.",
        )
    }.getOrNull()

    fun linkoraProcesses(): List<PcControlProcess> = runCatching {
        val myPid = Process.myPid()
        val systemUptimeSeconds = SystemClock.elapsedRealtime() / 1_000L
        val clkTck = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrNull()?.takeIf { it > 0L } ?: 100L
        val discovered = linkedSetOf<Int>()
        val queue = ArrayDeque<Int>()
        discovered += myPid
        queue += myPid
        while (queue.isNotEmpty() && discovered.size < PcControlTransport.MAX_PROCESSES) {
            val pid = queue.removeFirst()
            val taskDir = File("/proc/$pid/task")
            val childrenFiles = taskDir.listFiles()
                ?.map { File(it, "children") }
                ?.filter(File::isFile)
                .orEmpty()
            for (childrenFile in childrenFiles) {
                val raw = runCatching { childrenFile.readText() }.getOrNull() ?: continue
                for (childPid in PhoneProcParser.parseChildrenPids(raw)) {
                    if (discovered.size >= PcControlTransport.MAX_PROCESSES) break
                    if (discovered.add(childPid)) {
                        queue += childPid
                    }
                }
            }
        }
        listOf(
            File(appContext.filesDir, "valkey/valkey.pid"),
            File(appContext.filesDir, "mariadb/mariadb.pid"),
            File(appContext.filesDir, "nginx/logs/nginx.pid"),
        ).forEach { pidFile ->
            if (discovered.size < PcControlTransport.MAX_PROCESSES && pidFile.isFile) {
                val pid = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
                if (pid != null && pid > 0 && File("/proc/$pid/status").isFile) {
                    discovered += pid
                }
            }
        }
        discovered.mapNotNull { pid ->
            val statusText = runCatching { File("/proc/$pid/status").readText() }.getOrNull()
                ?: return@mapNotNull null
            val status = PhoneProcParser.parseStatus(statusText) ?: return@mapNotNull null
            val statText = runCatching { File("/proc/$pid/stat").readText() }.getOrNull()
            val startTicks = statText?.let(PhoneProcParser::parseStatStartTicks)
            val procUptime = PhoneProcParser.uptimeSecondsFromTicks(startTicks, systemUptimeSeconds, clkTck)
            val cmdBytes = runCatching { File("/proc/$pid/cmdline").readBytes() }.getOrNull() ?: ByteArray(0)
            val command = PhoneProcParser.normalizeCmdline(cmdBytes).ifBlank { status.name }
            PcControlProcess(
                pid = status.pid,
                parentPid = status.parentPid,
                role = PhoneProcParser.classifyRole(status.pid, myPid, status.name, command),
                name = status.name,
                state = status.state,
                threads = status.threads,
                rssKb = status.rssKb,
                uptimeSeconds = procUptime,
                command = command,
            )
        }
    }.getOrDefault(emptyList())

    fun network(
        hostingAccess: HostingAccess,
        activeKind: ProjectKind,
        projectOriginRunning: Boolean,
        mariaDbRunning: Boolean,
        listenerState: String,
        listenerAddress: String,
        tunnelState: TunnelConnectorState,
        valkeyInstalled: Boolean = false,
        valkeyRunning: Boolean = false,
        nginxInstalled: Boolean = false,
        nginxRunning: Boolean = false,
        nginxPort: Int = 8080,
        nginxBindHost: String = "127.0.0.1",
        nginxLan: Boolean = false,
    ): PcControlNetwork {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { iface -> iface.isUp && !iface.isLoopback }
                .take(PcControlTransport.MAX_INTERFACES)
                .map { iface ->
                    val addrs = iface.inetAddresses.toList()
                    val v4 = addrs.filterIsInstance<Inet4Address>().firstOrNull()
                    val v6 = addrs.filterIsInstance<Inet6Address>().firstOrNull()
                    PcControlNetworkInterface(
                        name = iface.name.orEmpty().ifBlank { "net" },
                        ipv4 = v4?.hostAddress,
                        ipv6 = v6?.hostAddress?.substringBefore('%'),
                        siteLocal = v4?.isSiteLocalAddress == true || v6?.isSiteLocalAddress == true,
                        up = iface.isUp,
                    )
                }
        }.getOrDefault(emptyList())

        val activeTransport = activeTransportName(interfaces)
        val firstLanIpv4 = interfaces.firstOrNull { it.siteLocal && it.ipv4 != null }?.ipv4
        val localNetworkUrl = if (hostingAccess == HostingAccess.LocalNetwork && firstLanIpv4 != null) {
            "http://$firstLanIpv4:${ProjectWorkspaceManager.LOCAL_PORT}"
        } else {
            null
        }
        val tunnelStatus = when (tunnelState) {
            is TunnelConnectorState.Stopped -> "stopped"
            is TunnelConnectorState.Starting -> "starting"
            is TunnelConnectorState.Running -> "running"
            is TunnelConnectorState.Reconnecting -> "reconnecting"
            is TunnelConnectorState.Error -> "error"
        }
        val tunnelHostname = when (tunnelState) {
            is TunnelConnectorState.Starting -> tunnelState.hostname
            is TunnelConnectorState.Running -> tunnelState.hostname
            is TunnelConnectorState.Reconnecting -> tunnelState.hostname
            is TunnelConnectorState.Error -> tunnelState.hostname
            is TunnelConnectorState.Stopped -> null
        }

        val ports = buildList {
            add(
                PcControlPortBinding(
                    port = ProjectWorkspaceManager.LOCAL_PORT,
                    protocol = "TCP/HTTP",
                    service = "project-${activeKind.id}",
                    bindHost = hostingAccess.bindHost,
                    listening = projectOriginRunning,
                    scope = if (hostingAccess == HostingAccess.LocalNetwork) "lan" else "loopback",
                ),
            )
            add(
                PcControlPortBinding(
                    port = MariaDbCredentialStore.PORT,
                    protocol = "TCP",
                    service = "mariadb",
                    bindHost = MariaDbCredentialStore.HOST,
                    listening = mariaDbRunning,
                    scope = "loopback",
                ),
            )
            if (valkeyInstalled || valkeyRunning) {
                add(
                    PcControlPortBinding(
                        port = top.linkora.mobile.valkey.ValkeyCredentialStore.PORT,
                        protocol = "TCP",
                        service = "valkey",
                        bindHost = top.linkora.mobile.valkey.ValkeyCredentialStore.HOST,
                        listening = valkeyRunning,
                        scope = "loopback",
                    ),
                )
            }
            if (nginxInstalled || nginxRunning) {
                add(
                    PcControlPortBinding(
                        port = nginxPort,
                        protocol = "TCP/HTTP",
                        service = "nginx",
                        bindHost = nginxBindHost,
                        listening = nginxRunning,
                        scope = if (nginxLan) "lan" else "loopback",
                    ),
                )
            }
            add(
                PcControlPortBinding(
                    port = PcControlTransport.DEFAULT_PORT,
                    protocol = "TCP/HTTP",
                    service = "pc-control",
                    bindHost = listenerAddress.ifBlank { "127.0.0.1" },
                    listening = listenerState == "listening",
                    scope = if (listenerState == "listening" && listenerAddress.isNotBlank()) "lan" else "stopped",
                ),
            )
        }

        return PcControlNetwork(
            hostingAccess = hostingAccess.id,
            bindHost = hostingAccess.bindHost,
            localNetworkUrl = localNetworkUrl,
            activeTransport = activeTransport,
            interfaces = interfaces,
            ports = ports,
            tunnelState = tunnelStatus,
            tunnelHostname = tunnelHostname,
            scopeNote = "Interfaces via Android NetworkInterface; ports reflect Linkora-owned services because Android SELinux blocks global /proc/net socket tables for non-root apps.",
        )
    }

    fun extensionPackageInfo(): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageInfo(
                BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(BuildConfig.PC_CONTROL_EXTENSION_PACKAGE, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun activeTransportName(interfaces: List<PcControlNetworkInterface>): String = when {
        interfaces.any { it.name.startsWith("tun") || it.name.startsWith("wg") } -> "vpn"
        interfaces.any { it.name.startsWith("eth") } -> "ethernet"
        interfaces.any {
            it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")
        } -> "wifi"
        interfaces.any {
            it.name.startsWith("rmnet") || it.name.startsWith("ccmni") || it.name.startsWith("pdp")
        } -> "cellular"
        interfaces.isNotEmpty() -> "online"
        else -> "offline"
    }

    companion object {
        fun directorySizeBytes(root: File, maxEntries: Int = 5_000): Long {
            var total = 0L
            var visited = 0
            fun walk(file: File) {
                if (visited >= maxEntries) return
                visited += 1
                if (runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)) return
                if (file.isFile) {
                    total += file.length()
                } else if (file.isDirectory) {
                    file.listFiles()?.forEach(::walk)
                }
            }
            walk(root)
            return total
        }
    }
}
