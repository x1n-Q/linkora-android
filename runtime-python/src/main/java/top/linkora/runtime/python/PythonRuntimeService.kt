package top.linkora.runtime.python

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleCapabilities
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.util.concurrent.Executors

class PythonRuntimeService : Service() {
    private val manager by lazy { PythonProcessManager(this) }
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "python-runtime-worker").apply { isDaemon = true }
    }
    private val descriptor by lazy {
        LinkoraModuleDescriptor(
            id = "top.linkora.runtime.python",
            name = "Python Runtime",
            kind = LinkoraModuleKind.Runtime,
            version = BuildConfig.PYTHON_VERSION,
            minimumHostApi = 1,
            maximumHostApi = 1,
            capabilities = setOf(
                "python.script.execution",
                LinkoraModuleCapabilities.RUNTIME_STATUS,
                LinkoraModuleCapabilities.RUNTIME_CONTROL,
            ),
        )
    }

    private val binder = object : ILinkoraRuntime.Stub() {
        override fun protocolVersion(): Int {
            authorizeCaller()
            return LinkoraPlatformContract.PROTOCOL_VERSION
        }

        override fun descriptor(): String {
            authorizeCaller()
            return LinkoraModuleWire.encodeDescriptor(descriptor)
        }

        override fun execute(request: String?): String {
            authorizeCaller()
            return runCatching {
                val fields = LinkoraModuleWire.decode(request.orEmpty())
                when (fields["action"]) {
                    "status" -> LinkoraModuleWire.encode(manager.status())
                    "logs" -> LinkoraModuleWire.encode(manager.logs())
                    "list" -> LinkoraModuleWire.encode(manager.listScripts())
                    "importUri" -> {
                        val uri = android.net.Uri.parse(fields.required("uri"))
                        require(uri.scheme == "content") { "Only content URIs are supported." }
                        runCatching { foreground("Importing Python script") }
                        worker.execute {
                            val result = runCatching { manager.importAndStart(uri) }
                            result.exceptionOrNull()?.let {
                                manager.reportFailure(it.message ?: "Python script could not start.")
                            }
                            runCatching {
                                updateNotification(
                                    if (result.isSuccess) "Python script is running" else "Python script could not start",
                                )
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting"))
                    }
                    "run" -> {
                        val scriptId = fields.required("scriptId")
                        val arguments = fields["arguments"].orEmpty()
                            .split('\n').filter(String::isNotBlank).take(MAX_ARGUMENTS)
                        runCatching { foreground("Starting Python script") }
                        worker.execute {
                            val result = runCatching { manager.startStoredScript(scriptId, arguments) }
                            result.exceptionOrNull()?.let {
                                manager.reportFailure(it.message ?: "Python script failed.")
                            }
                            runCatching {
                                updateNotification(
                                    if (result.isSuccess) "Python script started" else "Python script failed",
                                )
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting", "scriptId" to scriptId))
                    }
                    "runLast" -> {
                        val scriptId = manager.lastStoredScriptId()
                        runCatching { foreground("Starting Python script") }
                        worker.execute {
                            val result = runCatching { manager.startStoredScript(scriptId, emptyList()) }
                            result.exceptionOrNull()?.let {
                                manager.reportFailure(it.message ?: "Python script failed.")
                            }
                            runCatching {
                                updateNotification(
                                    if (result.isSuccess) "Python script started" else "Python script failed",
                                )
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting", "scriptId" to scriptId))
                    }
                    "stop" -> {
                        val result = manager.stop()
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        LinkoraModuleWire.encode(result)
                    }
                    else -> error("Unsupported Python action.")
                }
            }.getOrElse { errorResult(it.message ?: "Python request failed.") }
        }

        override fun status(sessionId: String?): String {
            authorizeCaller()
            return LinkoraModuleWire.encode(manager.status())
        }

        override fun stop(sessionId: String?): String {
            authorizeCaller()
            return runCatching { LinkoraModuleWire.encode(manager.stop()) }
                .getOrElse { errorResult(it.message ?: "Python shutdown failed.") }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                runCatching { manager.stop() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            ACTION_RUN_SCRIPT -> {
                val uri = intent.data
                foreground("Importing Python script")
                worker.execute {
                    val result = runCatching {
                        manager.importAndStart(uri ?: error("Python script URI is missing."))
                    }
                    result.exceptionOrNull()?.let {
                        manager.reportFailure(it.message ?: "Python script could not start.")
                    }
                    updateNotification(
                        if (result.isSuccess) "Python script is running" else "Python script could not start",
                    )
                }
            }
            ACTION_RUN_STORED_SCRIPT -> {
                foreground("Starting Python script")
                worker.execute {
                    val scriptId = intent.getStringExtra(EXTRA_SCRIPT_ID)?.takeIf(String::isNotBlank)
                        ?: runCatching { manager.lastStoredScriptId() }.getOrElse {
                            manager.reportFailure(it.message ?: "No imported Python script is available.")
                            updateNotification("No imported Python script is available")
                            return@execute
                        }
                    val result = runCatching { manager.startStoredScript(scriptId, emptyList()) }
                    result.exceptionOrNull()?.let {
                        manager.reportFailure(it.message ?: "Python script failed.")
                    }
                    updateNotification(
                        if (result.isSuccess) "Python script started" else "Python script failed",
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = binder.takeIf {
        intent?.action == LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION
    }

    override fun onDestroy() {
        runCatching { manager.stop() }
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun authorizeCaller() {
        if (android.os.Binder.getCallingUid() == android.os.Process.myUid()) return
        check(checkCallingPermission(BuildConfig.LINKORA_MODULE_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            "The caller is not authorized to use the Python runtime."
        }
    }

    private fun foreground(message: String) {
        startForeground(NOTIFICATION_ID, notification(message))
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Python runtime", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Python Runtime")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun errorResult(message: String): String = LinkoraModuleWire.encode(
        mapOf("status" to "error", "message" to message.take(512)),
    )

    companion object {
        const val ACTION_RUN_SCRIPT = "top.linkora.runtime.python.RUN_SCRIPT"
        const val ACTION_RUN_STORED_SCRIPT = "top.linkora.runtime.python.RUN_STORED_SCRIPT"
        const val ACTION_STOP = "top.linkora.runtime.python.STOP"
        const val EXTRA_SCRIPT_ID = "scriptId"
        private const val CHANNEL_ID = "python-runtime"
        private const val NOTIFICATION_ID = 1818
        private const val MAX_ARGUMENTS = 32
    }
}

private fun Map<String, String>.required(key: String): String =
    get(key)?.takeIf(String::isNotBlank) ?: error("Missing required field: $key")
