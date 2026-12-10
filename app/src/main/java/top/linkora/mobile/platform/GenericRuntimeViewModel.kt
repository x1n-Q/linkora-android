package top.linkora.mobile.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.linkora.mobile.platform.host.GrantStore
import top.linkora.mobile.platform.host.HostEventBus
import top.linkora.mobile.platform.host.ModuleGrant
import java.io.File

data class DiscoveredExtensionWithGrant(
    val extension: DiscoveredGenericExtension,
    val grant: ModuleGrant?,
) {
    val activeCapabilities: Set<String>
        get() = grant?.takeIf {
            it.signerSha256.equals(extension.signerSha256, ignoreCase = true) &&
                extension.trustTier.ordinal <= it.trustTier.ordinal
        }?.capabilities.orEmpty()
}

class GenericRuntimeViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val manager = GenericRuntimeHolder.get(appContext)
    private val registry = RuntimeRegistry(appContext)
    private val grantStore = GrantStore(appContext)

    val runtimes: StateFlow<Map<String, GenericRuntimeInstanceState>> = manager.runtimes

    private val _extensions = MutableStateFlow<List<DiscoveredExtensionWithGrant>>(emptyList())
    val extensions: StateFlow<List<DiscoveredExtensionWithGrant>> = _extensions.asStateFlow()

    init {
        refreshDiscovery()
    }

    fun refreshDiscovery() {
        manager.refreshDiscovery()
        refreshExtensions()
    }

    fun refreshExtensions() {
        val discovered = registry.discoverExtensions(includeUnlisted = manager.developerModeEnabled)
        _extensions.value = discovered.map { ext ->
            DiscoveredExtensionWithGrant(
                extension = ext,
                grant = grantStore.get(ext.packageName),
            )
        }
    }

    fun approveExtensionCapabilities(extension: DiscoveredGenericExtension, capabilities: Set<String>) {
        grantStore.grant(
            moduleId = extension.descriptor.id,
            packageName = extension.packageName,
            signerSha256 = extension.signerSha256,
            versionCode = extension.versionCode,
            trustTier = extension.trustTier,
            capabilities = capabilities,
        )
        refreshExtensions()
    }

    fun revokeExtensionAccess(packageName: String) {
        grantStore.revokeAll(packageName)
        HostEventBus.dropPackage(packageName)
        refreshExtensions()
    }

    fun refreshStatusAndLogs(runtimeId: String) = manager.refreshStatusAndLogs(runtimeId)

    fun start(
        runtimeId: String,
        projectId: String = "default",
        projectDir: File? = null,
        entry: String? = null,
        bindHost: String = "127.0.0.1",
        extraEnv: Map<String, String> = emptyMap(),
    ) = manager.startRuntime(
        runtimeId = runtimeId,
        projectId = projectId,
        projectDir = projectDir,
        entry = entry,
        bindHost = bindHost,
        extraEnv = extraEnv,
    )

    fun stop(runtimeId: String) = manager.stopRuntime(runtimeId)

    fun saveSettings(runtimeId: String, settings: Map<String, String>) =
        manager.saveSettings(runtimeId, settings)

    fun invokeAction(runtimeId: String, actionId: String, args: Map<String, String> = emptyMap()) =
        manager.invokeAction(runtimeId, actionId, args)
}
