package top.linkora.pccontrol.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlAuthorizationRulesTest {
    private val digest = "ab".repeat(32)

    private fun caller(
        uid: Int = 10_001,
        packages: List<String> = listOf(PcControlContract.EXTENSION_PACKAGE),
        permissionGranted: Boolean = true,
        signers: List<String> = listOf(digest),
    ) = PcControlCaller(uid, packages, permissionGranted, signers)

    @Test
    fun extensionWithPermissionAndMatchingSignerIsAllowed() {
        assertEquals(
            PcControlAuthorization.Allowed,
            PcControlAuthorizationRules.authorize(caller(), listOf(digest)),
        )
    }

    @Test
    fun signingCertificateFormattingDoesNotMatter() {
        val formatted = digest.uppercase().chunked(2).joinToString(":")

        assertEquals(
            PcControlAuthorization.Allowed,
            PcControlAuthorizationRules.authorize(caller(signers = listOf(formatted)), listOf(digest)),
        )
    }

    @Test
    fun unknownUidIsDenied() {
        assertDenied(
            PcControlAuthorizationRules.authorize(caller(uid = -1, packages = emptyList()), listOf(digest)),
            PcControlAuthorizationRules.REASON_UNKNOWN_CALLER,
        )
    }

    @Test
    fun mainAppCallerIsDenied() {
        assertDenied(
            PcControlAuthorizationRules.authorize(
                caller(packages = listOf(PcControlContract.BROKER_PACKAGE)),
                listOf(digest),
            ),
            PcControlAuthorizationRules.REASON_PACKAGE_MISMATCH,
        )
    }

    @Test
    fun sharedUidCallerIsDenied() {
        assertDenied(
            PcControlAuthorizationRules.authorize(
                caller(packages = listOf(PcControlContract.EXTENSION_PACKAGE, "top.linkora.other")),
                listOf(digest),
            ),
            PcControlAuthorizationRules.REASON_PACKAGE_MISMATCH,
        )
    }

    @Test
    fun missingPermissionIsDeniedEvenForTheRightPackage() {
        assertDenied(
            PcControlAuthorizationRules.authorize(caller(permissionGranted = false), listOf(digest)),
            PcControlAuthorizationRules.REASON_MISSING_PERMISSION,
        )
    }

    @Test
    fun differentSigningCertificateIsDenied() {
        assertDenied(
            PcControlAuthorizationRules.authorize(caller(signers = listOf("cd".repeat(32))), listOf(digest)),
            PcControlAuthorizationRules.REASON_SIGNER_MISMATCH,
        )
    }

    @Test
    fun missingCertificatesAreDenied() {
        assertDenied(
            PcControlAuthorizationRules.authorize(caller(signers = emptyList()), listOf(digest)),
            PcControlAuthorizationRules.REASON_SIGNER_MISMATCH,
        )
        assertDenied(
            PcControlAuthorizationRules.authorize(caller(), emptyList()),
            PcControlAuthorizationRules.REASON_SIGNER_MISMATCH,
        )
    }

    @Test
    fun packageIdentityIsCheckedBeforePermissions() {
        val decision = PcControlAuthorizationRules.authorize(
            caller(packages = listOf("com.example.attacker"), permissionGranted = false, signers = emptyList()),
            listOf(digest),
        )

        assertDenied(decision, PcControlAuthorizationRules.REASON_PACKAGE_MISMATCH)
    }

    private fun assertDenied(decision: PcControlAuthorization, reason: String) {
        assertTrue(decision is PcControlAuthorization.Denied)
        assertEquals(reason, (decision as PcControlAuthorization.Denied).reason)
    }
}
