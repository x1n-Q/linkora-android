package top.linkora.mobile.valkey

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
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

class ValkeyRuntimeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var operationJob: Job? = null
    private var monitorJob: Job? = null
    private var childProcess: Process? = null
    private var startedAtMs: Long? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stoppedByUser = false
    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    private var runtimeRequested: Boolean
        get() = preferences.getBoolean(KEY_RUNTIME_REQUESTED, false)
        set(value) = preferences.edit().putBoolean(KEY_RUNTIME_REQUESTED, value).apply()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        ValkeyRuntimeStatus.setCredentials(ValkeyCredentialStore.load(this))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_RESTART -> {
                runtimeRequested = true
                startServerProcess()
            }
            ACTION_STOP -> {
                runtimeRequested = false
                stopServerProcess()
            }
            null -> if (runtimeRequested) startServerProcess() else stopSelf()
            else -> stopSelf()
        }
        return if (runtimeRequested) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        releaseWakeLock()
        scope.cancel()
        if (stoppedByUser) {
            ValkeyRuntimeStatus.update(
                ValkeyRuntimePhase.Idle,
                "Optional key-value server is ready to start.",
            )
        } else if (ValkeyRuntimeStatus.state.value.phase !in setOf(
                ValkeyRuntimePhase.Idle,
                ValkeyRuntimePhase.Error,
            )
        ) {
            ValkeyRuntimeStatus.update(
                ValkeyRuntimePhase.Error,
                "Android stopped Valkey. Start the server again.",
            )
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startServerProcess() {
        stoppedByUser = false
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        acquireWakeLock()
        startForeground(NOTIFICATION_ID, buildNotification("Preparing Valkey"))

        operationJob = scope.launch {
            try {
                ValkeyRuntimeStatus.update(
                    ValkeyRuntimePhase.Preparing,
                    "Preparing private Valkey storage...",
                    clearLogs = true,
                )
                val installation = ValkeyBinary.resolve(applicationContext)
                val root = File(applicationContext.filesDir, "valkey")
                val dataDir = File(root, "data")
                val pidFile = File(root, "valkey.pid")
                check(dataDir.mkdirs() || dataDir.isDirectory) { "Valkey data directory could not be created." }
                val credentials = ValkeyCredentialStore.load(applicationContext)
                ValkeyRuntimeStatus.setCredentials(credentials)
                ValkeyRuntimeStatus.appendLog("Runtime: verified Valkey Runtime Pack ${installation.version}")

                reclaimStaleOwnedProcess(dataDir, pidFile)
                waitForPortRelease(credentials)

                val configFile = File(root, "valkey.conf")
                configFile.writeText(
                    buildString {
                        appendLine("requirepass ${credentials.password}")
                        appendLine("set-proc-title no")
                    },
                )
                configFile.setReadable(false, false)
                configFile.setWritable(false, false)
                configFile.setReadable(true, true)
                configFile.setWritable(true, true)

                ValkeyRuntimeStatus.update(
                    ValkeyRuntimePhase.Starting,
                    "Starting Valkey on ${credentials.host}:${credentials.port}...",
                )
                updateNotification("Starting Valkey")
                val process = ProcessBuilder(
                    listOf(
                        installation.executable.absolutePath,
                        configFile.absolutePath,
                        "--bind", credentials.host,
                        "--port", credentials.port.toString(),
                        "--protected-mode", "yes",
                        "--dir", dataDir.absolutePath,
                        "--dbfilename", "dump.rdb",
                        "--pidfile", pidFile.absolutePath,
                        "--daemonize", "no",
                        "--maxmemory", "64mb",
                        "--maxmemory-policy", "allkeys-lru",
                        "--save", "60", "1",
                        "--loglevel", "notice",
                    ),
                )
                    .directory(root)
                    .redirectErrorStream(true)
                    .apply {
                        environment()["HOME"] = root.absolutePath
                        environment()["TMPDIR"] = root.absolutePath
                    }
                    .start()
                childProcess = process
                startedAtMs = SystemClock.elapsedRealtime()
                val logJob = launch { readProcessOutput(process) }
                waitForReady(process, credentials)

                ValkeyRuntimeStatus.update(
                    ValkeyRuntimePhase.Running,
                    "Available to projects on ${credentials.host}:${credentials.port}.",
                )
                startMonitor(process)
                val exitCode = process.waitFor()
                logJob.join()
                if (childProcess === process) childProcess = null
                currentCoroutineContext().ensureActive()
                ValkeyRuntimeStatus.update(
                    ValkeyRuntimePhase.Error,
                    "Valkey stopped with exit code $exitCode. Review the Valkey log.",
                )
                updateNotification("Valkey stopped")
                runtimeRequested = false
                finishOperation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Valkey runtime failed", error)
                terminateProcess()
                ValkeyRuntimeStatus.appendLog(error.message ?: "Valkey could not start.")
                ValkeyRuntimeStatus.update(
                    ValkeyRuntimePhase.Error,
                    error.message ?: "Valkey could not start.",
                )
                updateNotification("Valkey failed")
                runtimeRequested = false
                finishOperation()
            }
        }
    }

    private fun stopServerProcess() {
        stoppedByUser = true
        ValkeyRuntimeStatus.update(ValkeyRuntimePhase.Stopping, "Stopping Valkey...")
        operationJob?.cancel()
        stopMonitor()
        terminateProcess()
        releaseWakeLock()
        operationJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun reclaimStaleOwnedProcess(dataDir: File, pidFile: File) {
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
        if (!isOwnedValkeyCommandLine(cmdlineArgs, dataDir, pidFile)) {
            Log.w(TAG, "Ignoring stale PID $stalePid because cmdline does not match this app's Valkey instance.")
            return
        }
        ValkeyRuntimeStatus.appendLog("Reclaiming previous Valkey process (PID $stalePid) after app restart...")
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
        if (!procDir.exists()) {
            runCatching { pidFile.delete() }
        }
    }

