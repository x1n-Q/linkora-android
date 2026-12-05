package top.linkora.pccontrol.contract

/** Facts about a Binder caller that the broker gathers before authorizing it. */
data class PcControlCaller(
    val uid: Int,
    val packageNames: List<String>,
    val permissionGranted: Boolean,
    val signerDigests: List<String>,
)

sealed interface PcControlAuthorization {
    data object Allowed : PcControlAuthorization
    data class Denied(val reason: String, val detail: String) : PcControlAuthorization
}

/**
 * Pure authorization policy for the broker. The Android adapter resolves the
 * caller's UID into packages, permission state and signing certificates, then
 * this policy makes the decision.
 *
 * Only the separately installed extension with the broker's own signing
 * certificate and the signature-level permission is allowed. Everything else
 * is denied, including the main app itself, shared UIDs, and third-party apps.
 */
object PcControlAuthorizationRules {
    const val REASON_UNKNOWN_CALLER = "unknown_caller"
    const val REASON_PACKAGE_MISMATCH = "package_mismatch"
    const val REASON_MISSING_PERMISSION = "missing_permission"
    const val REASON_SIGNER_MISMATCH = "signer_mismatch"

    fun authorize(
        caller: PcControlCaller,
        brokerSignerDigests: List<String>,
        expectedPackage: String = PcControlContract.EXTENSION_PACKAGE,
    ): PcControlAuthorization {
        if (caller.uid <= 0 || caller.packageNames.isEmpty()) {
            return PcControlAuthorization.Denied(
                REASON_UNKNOWN_CALLER,
                "The calling UID does not belong to an installed package.",
            )
        }
        if (caller.packageNames.size != 1 || caller.packageNames.single() != expectedPackage) {
            return PcControlAuthorization.Denied(
                REASON_PACKAGE_MISMATCH,
                "The calling UID does not belong to the PC Control extension.",
            )
        }
        if (!caller.permissionGranted) {
            return PcControlAuthorization.Denied(
                REASON_MISSING_PERMISSION,
                "The caller does not hold the PC Control broker permission.",
            )
        }
        val brokerSigners = PcControlSignatures.normalizeDigests(brokerSignerDigests)
        val callerSigners = PcControlSignatures.normalizeDigests(caller.signerDigests)
        if (brokerSigners.isEmpty() || callerSigners.isEmpty() || callerSigners != brokerSigners) {
            return PcControlAuthorization.Denied(
                REASON_SIGNER_MISMATCH,
                "The caller is not signed with the broker's signing certificate.",
            )
        }
        return PcControlAuthorization.Allowed
    }
}
