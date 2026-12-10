package top.linkora.mobile.nginx

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import top.linkora.mobile.MainActivity
import top.linkora.mobile.R
import top.linkora.mobile.runtime.RuntimeProcessTerminator

data class NginxConfigTestResult(
    val ok: Boolean,
    val exitCode: Int,
    val output: String,
)

class NginxRuntimeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var operationJob: Job? = null
    private var monitorJob: Job? = null
    private var childProcess: Process? = null
    private var startedAtMs: Long? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stoppedByUser = false
    private var runtimeRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopServerProcess()
            ACTION_RESTART -> startServerProcess(restart = true)
            ACTION_START -> startServerProcess(restart = false)
            null -> {
                if (runtimeRequested) startServerProcess(restart = true)
                else stopSelf()
            }
        }
        return if (runtimeRequested) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        releaseWakeLock()
        scope.cancel()
        if (stoppedByUser || NginxRuntimeStatus.state.value.phase == NginxRuntimePhase.Stopping) {
            NginxRuntimeStatus.update(NginxRuntimePhase.Idle, "Nginx stopped.")
        }
        super.onDestroy()
    }

    private fun startServerProcess(restart: Boolean) {
        if (!restart && childProcess?.isAlive == true && NginxRuntimeStatus.state.value.isRunning) {
            return
        }
        stoppedByUser = false
        runtimeRequested = true
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        acquireWakeLock()
        startForeground(NOTIFICATION_ID, buildNotification("Starting Nginx"))

        operationJob = scope.launch {
            try {
                NginxRuntimeStatus.update(
                    NginxRuntimePhase.Preparing,
                    "Preparing Nginx workspace and configuration...",
                    clearLogs = true,
                )
                val installation = NginxBinary.resolve(applicationContext)
                val settings = NginxConfigStore.loadSettings(applicationContext)
                NginxRuntimeStatus.setSettings(settings)
                val root = NginxConfigStore.rootDir(applicationContext)
                val confFile = NginxConfigStore.ensureLayout(applicationContext)
                val pidFile = NginxConfigStore.pidFile(applicationContext)
                NginxRuntimeStatus.appendLog("Runtime: verified Nginx Runtime Pack ${installation.version}")

                val checkResult = runConfigTest(applicationContext, confFile)
                checkResult.output.lines().filter(String::isNotBlank).forEach(NginxRuntimeStatus::appendLog)
                check(checkResult.ok) {
                    "nginx -t failed (exit ${checkResult.exitCode}): ${checkResult.output.lines().firstOrNull().orEmpty()}"
                }

                reclaimStaleOwnedProcess(root, confFile, pidFile)
                waitForPortRelease(settings.listenPort)

                NginxRuntimeStatus.update(
                    NginxRuntimePhase.Starting,
                    "Starting Nginx on ${settings.endpoint}...",
                )
                updateNotification("Starting Nginx")
                val process = ProcessBuilder(
                    listOf(
                        installation.executable.absolutePath,
                        "-p", root.absolutePath,
                        "-c", confFile.absolutePath,
                    ),
                )
                    .directory(root)
                    .redirectErrorStream(true)
                    .apply {
                        val libDir = installation.executable.parentFile?.absolutePath
                        if (!libDir.isNullOrBlank()) {
                            environment()["LD_LIBRARY_PATH"] = libDir
                        }
                        environment()["HOME"] = root.absolutePath
                        environment()["TMPDIR"] = NginxConfigStore.tempDir(applicationContext).absolutePath
                    }
                    .start()
                childProcess = process
                startedAtMs = SystemClock.elapsedRealtime()
                val logJob = launch { readProcessOutput(process) }
                waitForReady(process, settings.listenPort)

                val modeSummary = when (settings.mode) {
                    NginxMode.ReverseProxy -> "Proxying ${settings.endpoint} -> ${settings.upstreamUrl}"
                    NginxMode.StaticSite -> "Serving static files on ${settings.endpoint}"
                }
                NginxRuntimeStatus.update(NginxRuntimePhase.Running, modeSummary)
                startMonitor(process, settings)
                val exitCode = process.waitFor()
                logJob.join()
                if (childProcess === process) childProcess = null
                currentCoroutineContext().ensureActive()
                NginxRuntimeStatus.update(
                    NginxRuntimePhase.Error,
                    "Nginx stopped with exit code $exitCode. Review the Nginx log.",
                )
                updateNotification("Nginx stopped")
                runtimeRequested = false
                finishOperation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Nginx runtime failed", error)
                terminateProcess()
                NginxRuntimeStatus.appendLog(error.message ?: "Nginx could not start.")
                NginxRuntimeStatus.update(
                    NginxRuntimePhase.Error,
                    error.message ?: "Nginx could not start.",
                )
                updateNotification("Nginx failed")
                runtimeRequested = false
                finishOperation()
            }
        }
    }

    private fun stopServerProcess() {
        stoppedByUser = true
        runtimeRequested = false
        NginxRuntimeStatus.update(NginxRuntimePhase.Stopping, "Stopping Nginx...")
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        releaseWakeLock()
        operationJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun reclaimStaleOwnedProcess(root: File, confFile: File, pidFile: File) {
        if (!pidFile.isFile) return
        val stalePid = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
        if (stalePid == null || stalePid <= 0 || stalePid == AndroidProcess.myPid()) {
            runCatching { pidFile.delete() }
            return
        }
        val procDir = File("/proc/$stalePid")
        if (!procDir.exists()) {
            runCatching { pidFile.delete() }
            return
        }
        val cmdlineArgs = runCatching {
            File(procDir, "cmdline").readBytes()
                .toString(Charsets.UTF_8)
                .split('\u0000')
                .filter(String::isNotEmpty)
        }.getOrDefault(emptyList())
        if (!isOwnedNginxCommandLine(cmdlineArgs, root, confFile)) {
            Log.w(TAG, "Ignoring stale PID $stalePid because cmdline does not match this app's Nginx instance.")
            return
        }
        NginxRuntimeStatus.appendLog("Reclaiming previous Nginx process (PID $stalePid) after app restart...")
        runCatching { AndroidProcess.sendSignal(stalePid, OsConstants.SIGTERM) }
        repeat(30) {
            currentCoroutineContext().ensureActive()
            if (!procDir.exists()) {
                runCatching { pidFile.delete() }
                return
            }
            delay(100L)
        }
        if (procDir.exists()) {
            runCatching { AndroidProcess.sendSignal(stalePid, OsConstants.SIGKILL) }
            delay(200L)
        }
        runCatching { pidFile.delete() }
    }

    private suspend fun waitForPortRelease(port: Int) {
        repeat(PORT_RELEASE_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            if (!canConnect(port)) return
            delay(PORT_POLL_DELAY_MS)
        }
        check(!canConnect(port)) {
            "Port 127.0.0.1:$port is already in use by another process."
        }
    }

    private suspend fun waitForReady(process: Process, port: Int) {
        repeat(START_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            check(process.isAlive) { "Nginx exited before listening on 127.0.0.1:$port." }
            if (canConnect(port)) return
            delay(START_POLL_DELAY_MS)
        }
        error("Nginx did not start listening on 127.0.0.1:$port in time.")
    }

    private fun canConnect(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 400)
            true
        }
    } catch (_: IOException) {
        false
    }

    private suspend fun readProcessOutput(process: Process) {
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach(NginxRuntimeStatus::appendLog)
            }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            if (process.isAlive) throw error
        }
    }

    private fun startMonitor(process: Process, settings: NginxSettings) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (process.isAlive) {
                val uptime = ((SystemClock.elapsedRealtime() - (startedAtMs ?: SystemClock.elapsedRealtime())) / 1_000L)
                    .coerceAtLeast(0L)
                val memMb = readProcessMemoryMb()
                NginxRuntimeStatus.updateMetrics(uptime, memMb)
                updateNotification("Nginx ${settings.endpoint} · RAM $memMb MB")
                delay(MONITOR_REFRESH_MS)
            }
        }
    }

    private fun readProcessMemoryMb(): Long {
        val pidFile = NginxConfigStore.pidFile(applicationContext)
        val pid = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull() ?: return 1L
        val kb = runCatching {
            File("/proc/$pid/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }
                    ?.trim()
                    ?.split(Regex("\\s+"))
                    ?.getOrNull(1)
                    ?.toLongOrNull()
                    ?: 0L
            }
        }.getOrDefault(0L)
        return ((kb + 1_023L) / 1_024L).coerceAtLeast(1L)
    }

    private fun stopMonitor() {
        monitorJob?.cancel()
        monitorJob = null
        startedAtMs = null
    }

    private fun terminateProcess() {
        val process = childProcess ?: return
        RuntimeProcessTerminator.terminate(process)
        childProcess = null
    }

    private fun finishOperation() {
        stopMonitor()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:nginx-runtime")
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        ensureNotificationChannel()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Linkora Nginx")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Nginx reverse proxy",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    companion object {
        private const val TAG = "NginxRuntimeService"
        private const val CHANNEL_ID = "linkora_nginx_runtime"
        private const val NOTIFICATION_ID = 4109
        private const val PORT_RELEASE_ATTEMPTS = 25
        private const val PORT_POLL_DELAY_MS = 120L
        private const val START_ATTEMPTS = 40
        private const val START_POLL_DELAY_MS = 150L
        private const val MONITOR_REFRESH_MS = 5_000L

        const val ACTION_START = "top.linkora.mobile.nginx.START"
        const val ACTION_RESTART = "top.linkora.mobile.nginx.RESTART"
        const val ACTION_STOP = "top.linkora.mobile.nginx.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NginxRuntimeService::class.java).setAction(ACTION_START),
            )
        }

        fun restart(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NginxRuntimeService::class.java).setAction(ACTION_RESTART),
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, NginxRuntimeService::class.java).setAction(ACTION_STOP),
            )
        }

        fun runConfigTest(context: Context, confOverride: File? = null): NginxConfigTestResult {
            val installation = NginxBinary.resolve(context)
            val root = NginxConfigStore.rootDir(context)
            val conf = confOverride ?: NginxConfigStore.ensureLayout(context)
            val process = ProcessBuilder(
                listOf(
                    installation.executable.absolutePath,
                    "-p", root.absolutePath,
                    "-c", conf.absolutePath,
                    "-t",
                ),
            )
                .directory(root)
                .redirectErrorStream(true)
                .apply {
                    val libDir = installation.executable.parentFile?.absolutePath
                    if (!libDir.isNullOrBlank()) environment()["LD_LIBRARY_PATH"] = libDir
                    environment()["HOME"] = root.absolutePath
                    environment()["TMPDIR"] = NginxConfigStore.tempDir(context).absolutePath
                }
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            val exitCode = process.waitFor()
            return NginxConfigTestResult(
                ok = exitCode == 0,
                exitCode = exitCode,
                output = output.ifEmpty { if (exitCode == 0) "syntax is ok" else "nginx -t exited with $exitCode" },
            )
        }

        fun readRecentLogs(context: Context, maxLines: Int = 120): List<String> {
            val runtimeLines = NginxRuntimeStatus.state.value.logs
            val errorLines = NginxConfigStore.errorLogFile(context)
                .takeIf(File::isFile)
                ?.runCatching { readLines().takeLast(maxLines / 2) }
                ?.getOrDefault(emptyList())
                .orEmpty()
            val accessLines = NginxConfigStore.accessLogFile(context)
                .takeIf(File::isFile)
                ?.runCatching { readLines().takeLast(maxLines / 2).map { "[access] $it" } }
                ?.getOrDefault(emptyList())
                .orEmpty()
            return (runtimeLines + errorLines + accessLines).takeLast(maxLines)
        }

        internal fun isOwnedNginxCommandLine(
            cmdlineArgs: List<String>,
            rootDir: File,
            confFile: File,
        ): Boolean {
            if (cmdlineArgs.isEmpty()) return false
            val executable = cmdlineArgs.first()
            if (!executable.contains("libnginx_runtime.so") && !executable.endsWith("/nginx")) {
                return false
            }
            val expectedRoot = rootDir.absolutePath
            val expectedConf = confFile.absolutePath
            val hasRoot = cmdlineArgs.zipWithNext().any { (flag, value) ->
                flag == "-p" && value == expectedRoot
            }
            val hasConf = cmdlineArgs.zipWithNext().any { (flag, value) ->
                flag == "-c" && value == expectedConf
            }
            return hasRoot && hasConf
        }
    }
}
