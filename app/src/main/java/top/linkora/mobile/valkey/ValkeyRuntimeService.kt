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

