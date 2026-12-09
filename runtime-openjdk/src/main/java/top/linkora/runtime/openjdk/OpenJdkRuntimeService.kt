package top.linkora.runtime.openjdk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleCapabilities
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.util.concurrent.Executors

class OpenJdkRuntimeService : Service() {
    private val manager by lazy { OpenJdkProcessManager(this) }
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "openjdk-runtime-worker").apply { isDaemon = true }
    }
    private val descriptor by lazy {
        LinkoraModuleDescriptor(
            id = "top.linkora.runtime.openjdk",
            name = "OpenJDK Runtime",
            kind = LinkoraModuleKind.Runtime,
            version = BuildConfig.OPENJDK_VERSION,
            minimumHostApi = 1,
            maximumHostApi = 1,
            capabilities = setOf(
                "java.jar.execution",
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
                    "list" -> LinkoraModuleWire.encode(manager.listJars())
                    "importUri" -> {
                        val uri = android.net.Uri.parse(fields.required("uri"))
                        require(uri.scheme == "content") { "Only content URIs are supported." }
                        runCatching { foreground("Importing Java application") }
                        worker.execute {
                            val result = runCatching { manager.importAndStart(uri) }
                            result.exceptionOrNull()?.let { manager.reportFailure(it.message ?: "JAR could not start.") }
                            runCatching {
                                updateNotification(if (result.isSuccess) "Java application is running" else "JAR could not start")
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting"))
                    }
                    "run" -> {
                        val jarId = fields.required("jarId")
                        val arguments = fields["arguments"].orEmpty()
                            .split('\n').filter(String::isNotBlank).take(MAX_ARGUMENTS)
                        runCatching { foreground("Starting Java application") }
                        worker.execute {
                            val result = runCatching { manager.startStoredJar(jarId, arguments) }
                            result.exceptionOrNull()?.let { manager.reportFailure(it.message ?: "Java application failed.") }
                            runCatching {
                                updateNotification(if (result.isSuccess) "Java application started" else "Java application failed")
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting", "jarId" to jarId))
                    }
                    "runLast" -> {
                        val jarId = manager.lastStoredJarId()
                        runCatching { foreground("Starting Java application") }
                        worker.execute {
                            val result = runCatching { manager.startStoredJar(jarId, emptyList()) }
                            result.exceptionOrNull()?.let { manager.reportFailure(it.message ?: "Java application failed.") }
                            runCatching {
                                updateNotification(if (result.isSuccess) "Java application started" else "Java application failed")
                            }
                        }
                        LinkoraModuleWire.encode(mapOf("status" to "starting", "jarId" to jarId))
                    }
                    "stop" -> {
                        val result = manager.stop()
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        LinkoraModuleWire.encode(result)
                    }
                    else -> error("Unsupported OpenJDK action.")
                }
            }.getOrElse { errorResult(it.message ?: "OpenJDK request failed.") }
        }

        override fun status(sessionId: String?): String {
            authorizeCaller()
            return LinkoraModuleWire.encode(manager.status())
        }

        override fun stop(sessionId: String?): String {
            authorizeCaller()
            return runCatching { LinkoraModuleWire.encode(manager.stop()) }
                .getOrElse { errorResult(it.message ?: "Java shutdown failed.") }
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
            ACTION_RUN_JAR -> {
                val uri = intent.data
                foreground("Importing Java application")
                worker.execute {
                    val result = runCatching { manager.importAndStart(uri ?: error("JAR URI is missing.")) }
                    result.exceptionOrNull()?.let { manager.reportFailure(it.message ?: "JAR could not start.") }
                    updateNotification(if (result.isSuccess) "Java application is running" else "JAR could not start")
                }
            }
            ACTION_RUN_STORED_JAR -> {
                foreground("Starting Java application")
                worker.execute {
                    val jarId = intent.getStringExtra(EXTRA_JAR_ID)?.takeIf(String::isNotBlank)
                        ?: runCatching { manager.lastStoredJarId() }.getOrElse {
                            manager.reportFailure(it.message ?: "No imported JAR is available.")
                            updateNotification("No imported JAR is available")
                            return@execute
                        }
                    val result = runCatching { manager.startStoredJar(jarId, emptyList()) }
                    result.exceptionOrNull()?.let { manager.reportFailure(it.message ?: "Java application failed.") }
                    updateNotification(if (result.isSuccess) "Java application started" else "Java application failed")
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
            "The caller is not authorized to use the OpenJDK runtime."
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
                NotificationChannel(CHANNEL_ID, "OpenJDK runtime", NotificationManager.IMPORTANCE_LOW),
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
            .setContentTitle("OpenJDK Runtime")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun errorResult(message: String): String = LinkoraModuleWire.encode(
        mapOf("status" to "error", "message" to message.take(512)),
    )

    companion object {
        const val ACTION_RUN_JAR = "top.linkora.runtime.openjdk.RUN_JAR"
        const val ACTION_RUN_STORED_JAR = "top.linkora.runtime.openjdk.RUN_STORED_JAR"
        const val ACTION_STOP = "top.linkora.runtime.openjdk.STOP"
        const val EXTRA_JAR_ID = "jarId"
        private const val CHANNEL_ID = "openjdk-runtime"
        private const val NOTIFICATION_ID = 1817
        private const val MAX_ARGUMENTS = 32
    }
}

private fun Map<String, String>.required(key: String): String =
    get(key)?.takeIf(String::isNotBlank) ?: error("Missing required field: $key")
