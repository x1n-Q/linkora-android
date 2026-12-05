package top.linkora.mobile.pccontrol

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import top.linkora.mobile.BuildConfig
import top.linkora.pccontrol.contract.PcControlAuthorization
import top.linkora.pccontrol.contract.PcControlAuthorizationRules
import top.linkora.pccontrol.contract.PcControlCaller
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlSignatures
import java.security.MessageDigest

/**
 * Resolves a Binder caller UID into the facts the authorization policy needs.
 *
 * This runs on the binder thread inside [PcControlBroker.onTransact], before the
 * caller's parcel is unparcelled. A caller that fails here never reaches the
 * protocol handler.
 */
class PcControlCallerInspector(
    private val context: Context,
    private val packageManager: PackageManager = context.packageManager,
) {
    fun brokerSignerDigests(): List<String> = signerDigests(context.packageName)

    fun isTrustedExtension(): Boolean = PcControlSignatures.sameSignerSet(
        brokerSignerDigests(),
        signerDigests(BuildConfig.PC_CONTROL_EXTENSION_PACKAGE),
    )

    fun authorize(uid: Int, brokerSignerDigests: List<String>): PcControlAuthorization {
        val packageNames = runCatching {
            packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        val permissionGranted =
            context.checkCallingPermission(BuildConfig.PC_CONTROL_PERMISSION) == PackageManager.PERMISSION_GRANTED
        val callerSigners = if (packageNames.size == 1) signerDigests(packageNames.single()) else emptyList()
        return PcControlAuthorizationRules.authorize(
            caller = PcControlCaller(
                uid = uid,
                packageNames = packageNames,
                permissionGranted = permissionGranted,
                signerDigests = callerSigners,
            ),
            brokerSignerDigests = brokerSignerDigests,
            expectedPackage = BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
        )
    }

    private fun signerDigests(packageName: String): List<String> {
        val certificates = try {
            signingCertificates(packageName)
        } catch (missing: PackageManager.NameNotFoundException) {
            return emptyList()
        }
        return PcControlSignatures.normalizeDigests(certificates.map(::sha256))
    }

    private fun signingCertificates(packageName: String): List<Signature> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, flags)
            }
            @Suppress("DEPRECATION")
            return info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        }
        @Suppress("DEPRECATION")
        val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        @Suppress("DEPRECATION")
        return info.signatures?.toList().orEmpty()
    }

    private fun sha256(signature: Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString(separator = "") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
}
