package top.linkora.mobile.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import top.linkora.module.contract.ExtensionDescriptor
import top.linkora.module.contract.LinkoraModularContract
import top.linkora.module.contract.LinkoraTrustTier
import top.linkora.module.contract.RuntimeDescriptor
import java.io.File
import java.security.MessageDigest

data class DiscoveredGenericRuntime(
    val packageName: String,
    val serviceName: String,
    val versionCode: Long,
    val signerSha256: String,
    val trustTier: LinkoraTrustTier,
    val descriptor: RuntimeDescriptor,
    val abiCompatible: Boolean,
) {
    val componentName: ComponentName get() = ComponentName(packageName, serviceName)
}

data class DiscoveredGenericExtension(
    val packageName: String,
    val serviceName: String,
    val versionCode: Long,
    val signerSha256: String,
    val trustTier: LinkoraTrustTier,
    val descriptor: ExtensionDescriptor,
) {
    val componentName: ComponentName get() = ComponentName(packageName, serviceName)
}

/**
 * Discovers installed Generic Runtimes (`top.linkora.runtime.v3.BIND`) and
 * Generic Extensions (`top.linkora.extension.v3.BIND`) without binding to them,
 * reading their declarative JSON descriptors directly from their APK assets.
 */
class RuntimeRegistry(
    private val context: Context,
    private val officialSignerSha256: String = OFFICIAL_RELEASE_SIGNER,
    private val verifiedSignersByPackage: Map<String, Pair<String, LinkoraTrustTier>> = emptyMap(),
) {
    private val appContext = context.applicationContext

    fun discoverRuntimes(includeUnlisted: Boolean = true): List<DiscoveredGenericRuntime> {
        val pm = appContext.packageManager
        val intent = Intent(LinkoraModularContract.GENERIC_RUNTIME_ACTION)
        val services = queryServicesCompat(pm, intent)
        val deviceAbis = Build.SUPPORTED_ABIS.toSet()

        return services.mapNotNull { info ->
            val svc = info.serviceInfo ?: return@mapNotNull null
            val pkg = svc.packageName ?: return@mapNotNull null
            val cls = svc.name ?: return@mapNotNull null
            val signer = readSignerSha256(pm, pkg) ?: return@mapNotNull null
            val tier = resolveTrustTier(pkg, signer)
            if (tier == LinkoraTrustTier.Unlisted && !includeUnlisted) return@mapNotNull null

            val rawDescriptor = readAssetText(pm, pkg, LinkoraModularContract.ASSET_RUNTIME_DESCRIPTOR)
                ?: return@mapNotNull null
            val descriptor = runCatching { RuntimeDescriptor.fromJson(rawDescriptor) }
                .getOrNull() ?: return@mapNotNull null
            val versionCode = readVersionCode(pm, pkg)
            val abiCompatible = descriptor.abis.any { it in deviceAbis }

            DiscoveredGenericRuntime(
                packageName = pkg,
                serviceName = cls,
                versionCode = versionCode,
                signerSha256 = signer,
                trustTier = tier,
                descriptor = descriptor,
                abiCompatible = abiCompatible,
            )
        }.sortedWith(compareBy<DiscoveredGenericRuntime>({ it.trustTier.ordinal }, { it.descriptor.name.lowercase() }))
    }

    fun discoverExtensions(includeUnlisted: Boolean = true): List<DiscoveredGenericExtension> {
        val pm = appContext.packageManager
        val intent = Intent(LinkoraModularContract.GENERIC_EXTENSION_ACTION)
        val services = queryServicesCompat(pm, intent)

        return services.mapNotNull { info ->
            val svc = info.serviceInfo ?: return@mapNotNull null
            val pkg = svc.packageName ?: return@mapNotNull null
            val cls = svc.name ?: return@mapNotNull null
            val signer = readSignerSha256(pm, pkg) ?: return@mapNotNull null
            val tier = resolveTrustTier(pkg, signer)
            if (tier == LinkoraTrustTier.Unlisted && !includeUnlisted) return@mapNotNull null

            val rawDescriptor = readAssetText(pm, pkg, LinkoraModularContract.ASSET_EXTENSION_DESCRIPTOR)
                ?: return@mapNotNull null
            val descriptor = runCatching { ExtensionDescriptor.fromJson(rawDescriptor) }
                .getOrNull() ?: return@mapNotNull null
            val versionCode = readVersionCode(pm, pkg)

            DiscoveredGenericExtension(
                packageName = pkg,
                serviceName = cls,
                versionCode = versionCode,
                signerSha256 = signer,
                trustTier = tier,
                descriptor = descriptor,
            )
        }.sortedWith(compareBy<DiscoveredGenericExtension>({ it.trustTier.ordinal }, { it.descriptor.name.lowercase() }))
    }

    /**
     * Resolves the highest-priority compatible runtime whose descriptor `detect`
     * rules match the files in [projectDir] (or an explicit [overrideRuntimeId]).
     */
    fun resolveForProject(
        projectDir: File,
        runtimes: List<DiscoveredGenericRuntime> = discoverRuntimes(),
        overrideRuntimeId: String? = null,
    ): DiscoveredGenericRuntime? {
        val compatible = runtimes.filter { it.abiCompatible }
        if (!overrideRuntimeId.isNullOrBlank()) {
            compatible.firstOrNull { it.descriptor.id == overrideRuntimeId }?.let { return it }
        }
        val fileNames = projectDir.listFiles()?.map { it.name }?.toSet().orEmpty()
        return resolveForFileNames(fileNames, compatible)
    }

    internal fun resolveForFileNames(
        fileNames: Set<String>,
        runtimes: List<DiscoveredGenericRuntime>,
    ): DiscoveredGenericRuntime? = runtimes
        .asSequence()
        .filter { it.abiCompatible }
        .filter { it.descriptor.detect?.matches(fileNames) == true }
        .sortedWith(
            compareByDescending<DiscoveredGenericRuntime> { it.descriptor.detect?.priority ?: 0 }
                .thenBy { it.trustTier.ordinal }
                .thenBy { it.descriptor.id },
        )
        .firstOrNull()

    private fun resolveTrustTier(packageName: String, signerSha256: String): LinkoraTrustTier {
        if (signerSha256.equals(officialSignerSha256, ignoreCase = true)) {
            return LinkoraTrustTier.Official
        }
        val pinned = verifiedSignersByPackage[packageName]
        if (pinned != null && pinned.first.equals(signerSha256, ignoreCase = true)) {
            return pinned.second
        }
        return LinkoraTrustTier.Unlisted
    }

    @Suppress("DEPRECATION")
    private fun queryServicesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }

    private fun readAssetText(pm: PackageManager, packageName: String, assetName: String): String? =
        runCatching {
            val resources = pm.getResourcesForApplication(packageName)
            resources.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()

    @Suppress("DEPRECATION")
    private fun readVersionCode(pm: PackageManager, packageName: String): Long =
        runCatching {
            val info = pm.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
            else info.versionCode.toLong()
        }.getOrDefault(0L)

    @Suppress("DEPRECATION")
    private fun readSignerSha256(pm: PackageManager, packageName: String): String? {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return null

        val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners.firstOrNull()
            else signingInfo.signingCertificateHistory.firstOrNull()
        } else {
            info.signatures?.firstOrNull()
        } ?: return null

        return MessageDigest.getInstance("SHA-256")
            .digest(sig.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val OFFICIAL_RELEASE_SIGNER =
            "30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d"
    }
}
