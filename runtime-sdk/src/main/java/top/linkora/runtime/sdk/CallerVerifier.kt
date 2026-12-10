package top.linkora.runtime.sdk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import java.security.MessageDigest

/**
 * Verifies that an incoming Binder call originates from a trusted Linkora Core
 * host package signed with an approved certificate.
 */
class CallerVerifier(
    private val context: Context,
    private val trustedHostPackages: Set<String> = DEFAULT_HOST_PACKAGES,
    private val trustedSignersSha256: Set<String> = defaultTrustedSigners(context),
) {
    data class VerifiedCaller(
        val uid: Int,
        val packageName: String,
        val signerSha256: String,
    )

    fun verifyCallingUid(callingUid: Int = Binder.getCallingUid()): VerifiedCaller? {
        val pm = context.packageManager
        val packages = pm.getPackagesForUid(callingUid) ?: return null
        for (pkg in packages) {
            if (pkg !in trustedHostPackages) continue
            val signers = readSignerSha256s(pm, pkg)
            val matched = signers.firstOrNull { it in trustedSignersSha256 }
            if (matched != null) {
                return VerifiedCaller(uid = callingUid, packageName = pkg, signerSha256 = matched)
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun readSignerSha256s(pm: PackageManager, packageName: String): Set<String> {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return emptySet()

        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures ?: emptyArray()
        }
        return sigs.map { sig ->
            MessageDigest.getInstance("SHA-256")
                .digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    companion object {
        const val LINKORA_PRODUCTION_SIGNER_SHA256 =
            "30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d"
        const val LINKORA_DEBUG_SIGNER_SHA256 =
            "a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2"

        val DEFAULT_HOST_PACKAGES = setOf(
            "top.linkora.mobile",
            "top.linkora.mobile.pccontrolqa",
            "top.linkora.mobile.runtimeqa",
            "top.linkora.mobile.debug",
        )

        fun defaultTrustedSigners(context: Context): Set<String> = buildSet {
            add(LINKORA_PRODUCTION_SIGNER_SHA256)
            val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (isDebuggable) {
                add(LINKORA_DEBUG_SIGNER_SHA256)
            }
        }
    }
}
