package top.linkora.mobile.module

data class LinkoraVerifiedModuleIdentity(
    val packageName: String,
    val moduleId: String,
    val signerSha256: String,
)

/**
 * Certificate-pinned identities approved through the Linkora verification process.
 *
 * This list is intentionally empty until the external verification registry and
 * its signed-catalog updater are available. A module cannot verify itself through
 * manifest metadata or its display name.
 */
object LinkoraVerifiedModuleCatalog {
    private val approved = emptySet<LinkoraVerifiedModuleIdentity>()

    fun isVerified(
        packageName: String,
        moduleId: String,
        signerDigests: Set<String>,
    ): Boolean = approved.any { identity ->
        identity.packageName == packageName &&
            identity.moduleId == moduleId &&
            identity.signerSha256 in signerDigests
    }
}
