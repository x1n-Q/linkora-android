package top.linkora.extension.pccontrol

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlSignatures
import java.security.MessageDigest

/**
 * Verifies that the component this extension bound to is really the Linkora
 * main app signed with the same certificate. The broker verifies the extension
 * in the other direction; neither side trusts a package name alone.
 */
class PcControlBindingGuard(context: Context) {
    private val context = context.applicationContext
    private val packageManager: PackageManager = this.context.packageManager

    fun isTrustedBroker(component: ComponentName): Boolean {
        if (component.packageName != BuildConfig.PC_CONTROL_BROKER_PACKAGE) return false
        val own = signerDigests(context.packageName)
        if (own.isEmpty()) return false
        return PcControlSignatures.sameSignerSet(
            own,
            signerDigests(BuildConfig.PC_CONTROL_BROKER_PACKAGE),
        )
    }

    fun signerDigests(packageName: String): List<String> {
        val signatures = try {
            signingCertificates(packageName)
        } catch (missing: PackageManager.NameNotFoundException) {
            return emptyList()
        }
        return PcControlSignatures.normalizeDigests(signatures.map(::sha256))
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
