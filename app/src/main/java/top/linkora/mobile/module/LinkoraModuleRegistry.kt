package top.linkora.mobile.module

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.Signature
import android.os.Build
import android.os.Bundle
import java.security.MessageDigest
import top.linkora.mobile.BuildConfig
import top.linkora.module.contract.LinkoraModuleContract
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind

enum class LinkoraModuleState {
    Ready,
    Incompatible,
    Invalid,
}

enum class LinkoraModuleTrust {
    Official,
    Verified,
    Community,
}

data class LinkoraModuleInspection(
    val packageName: String,
    val serviceName: String,
    val descriptor: LinkoraModuleDescriptor?,
    val state: LinkoraModuleState,
    val trust: LinkoraModuleTrust,
    val message: String,
)

/** Discovers optional modules through one stable intent instead of package allowlists. */
class LinkoraModuleRegistry(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    fun discover(): List<LinkoraModuleInspection> {
        val candidates = queryServices()
            .sortedBy { it.serviceInfo?.packageName.orEmpty() }
            .map(::inspect)
        return resolveModuleIdCollisions(candidates)
    }

    private fun inspect(resolveInfo: ResolveInfo): LinkoraModuleInspection {
        val service = resolveInfo.serviceInfo
            ?: return invalid(
                "unknown",
                "unknown",
                LinkoraModuleTrust.Community,
                "The module has no service information.",
            )
        val packageName = service.packageName
        val serviceName = service.name
        val official = packageManager.checkSignatures(
            appContext.packageName,
            packageName,
        ) == PackageManager.SIGNATURE_MATCH
        var trust = if (official) LinkoraModuleTrust.Official else LinkoraModuleTrust.Community
        if (!service.enabled || !service.applicationInfo.enabled) {
            return invalid(packageName, serviceName, trust, "The module is disabled in Android settings.")
        }
        if (!service.exported) {
            return invalid(packageName, serviceName, trust, "The module service is not exported to Linkora.")
        }
        if (service.permission != BuildConfig.LINKORA_MODULE_PERMISSION) {
            return invalid(
                packageName,
                serviceName,
                trust,
                "The module does not require the Linkora host permission.",
            )
        }
        val descriptor = try {
            descriptor(service.metaData)
        } catch (error: Exception) {
            return invalid(
                packageName,
                serviceName,
                trust,
                error.message ?: "The module descriptor is invalid.",
            )
        }
        if (!official && LinkoraVerifiedModuleCatalog.isVerified(
                packageName = packageName,
                moduleId = descriptor.id,
                signerDigests = signerDigests(packageName),
            )
        ) {
            trust = LinkoraModuleTrust.Verified
        }
        if (!descriptor.supportsHost()) {
            return LinkoraModuleInspection(
                packageName = packageName,
                serviceName = serviceName,
                descriptor = descriptor,
                state = LinkoraModuleState.Incompatible,
                trust = trust,
                message = "Requires Linkora host API ${descriptor.minimumHostApi}-${descriptor.maximumHostApi}.",
            )
        }
        val message = when (trust) {
            LinkoraModuleTrust.Official -> "Official Linkora module ${descriptor.version} is ready."
            LinkoraModuleTrust.Verified -> "Third-party module reviewed and approved by Linkora."
            LinkoraModuleTrust.Community ->
                "This extension is not verified by Linkora. Review its publisher, source code, " +
                    "and requested capabilities before enabling it."
        }
        return LinkoraModuleInspection(
            packageName = packageName,
            serviceName = serviceName,
            descriptor = descriptor,
            state = LinkoraModuleState.Ready,
            trust = trust,
            message = message,
        )
    }

    private fun descriptor(metadata: Bundle?): LinkoraModuleDescriptor {
        requireNotNull(metadata) { "The module descriptor is missing." }
        return LinkoraModuleDescriptor(
            id = metadata.requiredString(LinkoraModuleContract.META_ID),
            name = metadata.requiredString(LinkoraModuleContract.META_NAME),
            kind = LinkoraModuleKind.fromWire(metadata.requiredString(LinkoraModuleContract.META_KIND)),
            version = metadata.requiredString(LinkoraModuleContract.META_VERSION),
            minimumHostApi = metadata.requiredPositiveInt(LinkoraModuleContract.META_HOST_API_MIN),
            maximumHostApi = metadata.requiredPositiveInt(LinkoraModuleContract.META_HOST_API_MAX),
            capabilities = metadata.requiredString(LinkoraModuleContract.META_CAPABILITIES)
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toSet(),
            optional = metadata.getBoolean(LinkoraModuleContract.META_OPTIONAL, true),
        )
    }

    @Suppress("DEPRECATION")
    private fun queryServices(): List<ResolveInfo> {
        val intent = Intent(LinkoraModuleContract.DISCOVERY_ACTION)
        val flags = PackageManager.GET_META_DATA.toLong()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags))
        } else {
            packageManager.queryIntentServices(intent, flags.toInt())
        }
    }

    private fun signerDigests(packageName: String): Set<String> = runCatching {
        signingCertificates(packageName).mapTo(linkedSetOf()) { it.sha256() }
    }.getOrDefault(emptySet())

    @Suppress("DEPRECATION")
    private fun signingCertificates(packageName: String): List<Signature> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(flags.toLong()),
                )
            } else {
                packageManager.getPackageInfo(packageName, flags)
            }
            return info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        }
        return packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            .signatures
            ?.toList()
            .orEmpty()
    }

    private fun Signature.sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(toByteArray())
        .joinToString("") { byte -> "%02x".format(byte) }

    private fun invalid(
        packageName: String,
        serviceName: String,
        trust: LinkoraModuleTrust,
        message: String,
    ) =
        LinkoraModuleInspection(
            packageName = packageName,
            serviceName = serviceName,
            descriptor = null,
            state = LinkoraModuleState.Invalid,
            trust = trust,
            message = message,
        )

    private fun Bundle.requiredString(key: String): String =
        getString(key)?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("Missing module metadata: $key")

    private fun Bundle.requiredPositiveInt(key: String): Int =
        getInt(key, -1).takeIf { it > 0 }
            ?: throw IllegalArgumentException("Invalid module metadata: $key")
}

internal fun resolveModuleIdCollisions(
    candidates: List<LinkoraModuleInspection>,
): List<LinkoraModuleInspection> {
    val groups = candidates
        .filter { it.descriptor != null }
        .groupBy { it.descriptor!!.id.lowercase() }
    return candidates.map { inspection ->
        val id = inspection.descriptor?.id?.lowercase() ?: return@map inspection
        val collisions = groups[id].orEmpty()
        if (collisions.size <= 1) return@map inspection

        val highestTrust = collisions.maxOf { it.trust.priority }
        val preferred = collisions.filter { it.trust.priority == highestTrust }
        when {
            inspection.trust.priority < highestTrust -> inspection.copy(
                state = LinkoraModuleState.Invalid,
                message = "A more trusted installed module uses the same module ID.",
            )
            preferred.size > 1 -> inspection.copy(
                state = LinkoraModuleState.Invalid,
                message = "Another installed module with the same trust level uses this module ID.",
            )
            else -> inspection
        }
    }
}

private val LinkoraModuleTrust.priority: Int
    get() = when (this) {
        LinkoraModuleTrust.Official -> 3
        LinkoraModuleTrust.Verified -> 2
        LinkoraModuleTrust.Community -> 1
    }
