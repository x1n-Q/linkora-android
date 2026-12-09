package top.linkora.pccontrol.contract.transport

import java.security.SecureRandom

/**
 * User-configurable LAN Server Management security posture.
 *
 * Both [requirePairing] and [useHttps] default to `true`. Neither setting is
 * ever downgraded automatically after an error; changes happen only on an
 * explicit user action on the phone.
 */
data class PcControlPanelSecurityConfig(
    val requirePairing: Boolean = true,
    val useHttps: Boolean = true,
) {
    val transportScheme: String
        get() = if (useHttps) SCHEME_HTTPS else SCHEME_HTTP

    fun activeWarnings(): List<String> = buildList {
        if (!useHttps) {
            add(
                if (requirePairing) {
                    "Unencrypted HTTP is active. Panel traffic—including pairing codes, session tokens, project files, and database queries—can be observed or altered by others on this network."
                } else {
                    "Unencrypted HTTP is active. Panel traffic—including project files and database queries—can be observed or altered by others on this network."
                },
            )
        }
        if (!requirePairing) {
            add(
                "Browser pairing is disabled. Any device on the same local network can open the panel and perform project, server, and database operations without a paired session.",
            )
        }
    }

    companion object {
        const val SCHEME_HTTPS = "https"
        const val SCHEME_HTTP = "http"
    }
}

/**
 * Durable per-client session for a browser or API client paired with the
 * phone-hosted LAN Server Management panel.
 *
 * Only the SHA-256 hex digest of the bearer token ([tokenHash]) is persisted;
 * the raw session token is returned once upon pairing and never stored in plain
 * text on disk. Each session is bound to [transportId], [transportScheme], and
 * (when HTTPS is active) [tlsFingerprint] so transport identity rotation or
 * security mode changes immediately invalidate all previously issued sessions.
 */
data class PcControlPanelSession(
    val sessionId: String,
    val tokenHash: String,
    val clientName: String,
    val transportId: String,
    val tlsFingerprint: String = "",
    val transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val revoked: Boolean = false,
) {
    fun isExpired(nowMs: Long): Boolean = nowMs >= expiresAtEpochMs

    fun isActive(
        currentTransportId: String,
        nowMs: Long,
        currentTlsFingerprint: String? = null,
        currentTransportScheme: String? = null,
    ): Boolean {
        if (revoked || currentTransportId.isBlank()) return false
        if (!PcControlCrypto.constantTimeEquals(transportId, currentTransportId)) return false
        if (currentTransportScheme != null && transportScheme != currentTransportScheme) return false
        if (currentTransportScheme == PcControlPanelSecurityConfig.SCHEME_HTTP) {
            if (tlsFingerprint.isNotEmpty()) return false
        } else if (currentTlsFingerprint != null) {
            if (!PcControlTls.isValidFingerprint(currentTlsFingerprint) ||
                !PcControlTls.isValidFingerprint(tlsFingerprint) ||
                !PcControlCrypto.constantTimeEquals(tlsFingerprint, currentTlsFingerprint)
            ) {
                return false
            }
        }
        return !isExpired(nowMs)
    }
}

/** Result of validating a per-client panel session token. */
sealed interface PanelSessionValidation {
    data class Valid(val session: PcControlPanelSession) : PanelSessionValidation
    data object Missing : PanelSessionValidation
    data object Invalid : PanelSessionValidation
    data class Expired(val sessionId: String) : PanelSessionValidation
    data class Revoked(val sessionId: String?) : PanelSessionValidation

    val errorCode: String
        get() = when (this) {
            is Valid -> ""
            Missing -> "panel_auth_required"
            Invalid -> "panel_session_invalid"
            is Expired -> "panel_session_expired"
            is Revoked -> "panel_session_revoked"
        }

    val errorMessage: String
        get() = when (this) {
            is Valid -> ""
            Missing -> "Pair this browser or client with the pairing code shown on your phone."
            Invalid -> "This panel session is invalid. Pair again using the code on your phone."
            is Expired -> "This panel session has expired. Generate a new pairing code on your phone."
            is Revoked -> "This panel session was revoked on the phone, or the HTTPS/security mode changed. Pair again to reconnect."
        }
}

