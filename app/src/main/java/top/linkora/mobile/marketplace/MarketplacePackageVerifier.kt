package top.linkora.mobile.marketplace

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Checks catalog identity before an APK is handed to Android's installer. */
object MarketplacePackageVerifier {
    fun verify(context: Context, archive: File, listing: MarketplaceListing): PackageInfo {
        check(archive.isFile) { "The module installer is missing." }
        val packageManager = context.packageManager
        val packageInfo = checkNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageArchiveInfo(
                    archive.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                packageManager.getPackageArchiveInfo(
                    archive.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageArchiveInfo(
                    archive.absolutePath,
                    PackageManager.GET_SIGNATURES,
                )
            },
        ) { "The downloaded file is not a readable Android package." }

        val expectedPackageName = checkNotNull(listing.packageName) {
            "The catalog does not declare an Android package name."
        }
        check(packageInfo.packageName == expectedPackageName) {
            "The APK package does not match the catalog."
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
        check(versionCode == listing.versionCode) {
            "The APK version code does not match the catalog."
        }
        check(packageInfo.versionName == listing.version) {
            "The APK version does not match the catalog."
        }
        val signerDigests = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners.orEmpty().map(::sha256)
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures.orEmpty().map(::sha256)
        }.toSet()
        check(listing.distribution?.signerSha256 in signerDigests) {
            "The APK signer does not match the catalog."
        }
        return packageInfo
    }

    private fun sha256(signature: android.content.pm.Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
