package top.linkora.mobile.pccontrol

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import top.linkora.pccontrol.contract.transport.PcControlRuntime
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Discovers installed independent v2 runtime modules (such as PostgreSQL,
 * OpenJDK, and Python) via `top.linkora.runtime.v2.BIND` and bridges bounded,
 * allow-listed status, upload, and control actions for Server Management.
 *
 * Uninstalled v2 runtimes are never synthesized and remain completely hidden.
 */
class PcControlV2RuntimeBridge(context: Context) {
    private val appContext = context.applicationContext
    private val projectsRoot = File(appContext.filesDir, "panel-v2-projects")
    private val activeUploads = ConcurrentHashMap<String, UploadSession>()
    private val pinnedConnections = ConcurrentHashMap<String, ServiceConnection>()

    data class DiscoveredV2Runtime(
        val id: String,
        val name: String,
        val packageName: String,
        val serviceClassName: String,
        val version: String,
        val summary: String,
        val capabilities: List<String>,
    ) {
        val isPostgres: Boolean get() = "database.postgresql" in capabilities
        val isPython: Boolean get() = "python.script.execution" in capabilities
        val isOpenJdk: Boolean get() = "java.jar.execution" in capabilities
        val isRunnableProject: Boolean get() = isPython || isOpenJdk
    }

    data class ActionResult(
        val statusCode: Int,
        val jsonBody: String,
        val auditSubject: String,
        val ok: Boolean,
    )

    private data class UploadSession(
        val uploadId: String,
        val packageName: String,
        val fileName: String,
        val stagingFile: File,
        val maxBytes: Long,
        var writtenBytes: Long = 0L,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    private data class UploadedArtifactMeta(
        val fileName: String,
        val sizeBytes: Long,
        val file: File,
    )

    @Suppress("DEPRECATION")
    fun discoverInstalled(): List<DiscoveredV2Runtime> {
        val pm = appContext.packageManager
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
        val flags = PackageManager.GET_META_DATA.toLong()
        val services = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags))
            } else {
                pm.queryIntentServices(intent, flags.toInt())
            }
        }.getOrDefault(emptyList())

        return services.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            val requiredPermission = service.permission?.takeIf(String::isNotBlank)
            if (requiredPermission != null &&
                appContext.checkSelfPermission(requiredPermission) != PackageManager.PERMISSION_GRANTED
            ) {
                return@mapNotNull null
            }
            val meta = service.metaData ?: return@mapNotNull null
            val id = meta.getString(LinkoraPlatformContract.META_ID)?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val name = meta.getString(LinkoraPlatformContract.META_NAME)?.takeIf(String::isNotBlank) ?: id
            val version = meta.get(LinkoraPlatformContract.META_VERSION)?.toString()?.trim().orEmpty()
            val summary = meta.getString(LinkoraPlatformContract.META_SUMMARY).orEmpty()
            val capabilities = meta.getString(LinkoraPlatformContract.META_PROVIDES)
                .orEmpty()
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
            DiscoveredV2Runtime(
                id = id,
                name = name,
                packageName = service.packageName,
                serviceClassName = service.name,
                version = version,
                summary = summary,
                capabilities = capabilities,
            )
        }.distinctBy { it.packageName to it.id }.sortedBy { it.name.lowercase() }
    }

