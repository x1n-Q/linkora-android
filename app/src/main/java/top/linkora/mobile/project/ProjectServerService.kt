package top.linkora.mobile.project

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import top.linkora.mobile.MainActivity
import top.linkora.mobile.R

class ProjectServerService : Service() {
    private var server: StaticSiteServer? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESTART) {
            server?.stop()
            server = null
            _running.value = false
            _startedAtElapsedMs.value = null
            startServer()
        }
        return if (server == null) START_NOT_STICKY else START_STICKY
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        _running.value = false
        _startedAtElapsedMs.value = null
        appendLog("Static project server stopped.")
        super.onDestroy()
    }

    private fun startServer() {
        try {
            server = StaticSiteServer(applicationContext).apply {
                start(5_000, false)
            }
            _running.value = true
            _startedAtElapsedMs.value = SystemClock.elapsedRealtime()
            appendLog("Static project server listening on ${ProjectWorkspaceManager.LOCAL_URL}.")
        } catch (error: Exception) {
            server = null
            _running.value = false
            _startedAtElapsedMs.value = null
            appendLog("Static project server failed: ${error.message ?: "port unavailable"}")
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildFailureNotification(error.message),
            )
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Local project server",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps the active Linkora project available locally."
            },
        )
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_linkora_notification)
        .setContentTitle("Linkora project is running")
        .setContentText(ProjectWorkspaceManager.LOCAL_URL)
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    private fun buildFailureNotification(detail: String?) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_linkora_notification)
            .setContentTitle("Project server could not start")
            .setContentText(detail?.take(120) ?: "Port 8787 may already be in use.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    detail ?: "Port 8787 may already be in use. Open Linkora and try again.",
                ),
            )
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    companion object {
        private const val ACTION_RESTART = "top.linkora.mobile.project.RESTART"
        private const val CHANNEL_ID = "linkora_project_server"
        private const val NOTIFICATION_ID = 8787
        private const val MAX_LOG_LINES = 80

        private val _running = MutableStateFlow(false)
        private val _startedAtElapsedMs = MutableStateFlow<Long?>(null)
        private val _logs = MutableStateFlow<List<String>>(emptyList())

        /** True while the static server for the active project is serving. */
        val running: StateFlow<Boolean> = _running.asStateFlow()
        val logs: StateFlow<List<String>> = _logs.asStateFlow()

        fun uptimeSeconds(): Long? {
            if (!_running.value) return null
            val startedAt = _startedAtElapsedMs.value ?: return null
            return ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(0L)
        }

        private fun appendLog(line: String) {
            val clean = line.replace(Regex("[\\p{Cntrl}&&[^\\t]]"), "").take(500)
            if (clean.isBlank()) return
            _logs.update { (it + clean).takeLast(MAX_LOG_LINES) }
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ProjectServerService::class.java),
            )
        }

        fun restart(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ProjectServerService::class.java).setAction(ACTION_RESTART),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ProjectServerService::class.java))
        }
    }
}
