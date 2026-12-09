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

sealed interface PanelPairOutcome {
    data class Paired(
        val session: PcControlPanelSession,
        val sessionToken: String,
    ) : PanelPairOutcome

    data class Rejected(
        val status: Int,
        val errorCode: String,
        val message: String,
        val auditSubject: String,
    ) : PanelPairOutcome
}

/** Snapshot of an open pairing window read inside a synchronized transaction. */
data class PanelPairingWindowState(
    val code: String,
    val expiresAtEpochMs: Long,
    val attempts: Int,
)

/**
 * Transactional handle invoked inside a single synchronized critical section
 * so pairing validation, attempt accounting, single-use code consumption, and
 * session persistence execute atomically.
 */
interface PanelPairingTransaction {
    fun readWindow(): PanelPairingWindowState?
    fun writeAttempts(attempts: Int)
    fun ensureTransportId(): String
    fun commitPairedSessionAndConsumeWindow(session: PcControlPanelSession): Boolean
}

/** Decoded transport mode, TLS identity (when HTTPS), and optional client bearer token. */
data class PanelRelayAuth(
    val transportScheme: String?,
    val tlsFingerprint: String?,
    val sessionToken: String?,
)

/**
 * Extracts and forwards the listener transport mode (`https` + verified TLS
 * SHA-256 fingerprint, or explicit `http` when user disabled HTTPS) and
 * optional per-client bearer token across [PcControlRelay.Request.envelope]
 * without changing the Binder wire format.
 */
object PanelAuthHeader {
    private const val TLS_PREFIX = "panel-tls:"
    private const val HTTP_PREFIX = "panel-http"
    private const val SESSION_SEPARATOR = ";session:"
    private const val BEARER_PREFIX = "bearer "
    private const val MAX_TOKEN_CHARS = 256

    fun extractBearerToken(headers: Map<String, String>): String? {
        val rawAuthorization = headers["authorization"]?.trim().orEmpty()
        val fromAuth = if (rawAuthorization.length > BEARER_PREFIX.length &&
            rawAuthorization.substring(0, BEARER_PREFIX.length).equals(BEARER_PREFIX, ignoreCase = true)
        ) {
            rawAuthorization.substring(BEARER_PREFIX.length).trim()
        } else {
            ""
        }
        val candidate = fromAuth.ifEmpty {
            headers[PcControlTransport.HEADER_PANEL_SESSION]?.trim().orEmpty()
        }
        if (candidate.isEmpty() || candidate.length > MAX_TOKEN_CHARS) return null
        if (candidate.any { it.isISOControl() || it.isWhitespace() }) return null
        return candidate
    }

    fun encodeRelayEnvelope(tlsFingerprint: String, sessionToken: String?): String {
        require(PcControlTls.isValidFingerprint(tlsFingerprint)) {
            "A verified TLS certificate SHA-256 fingerprint is required for HTTPS panel relay envelopes."
        }
        return if (sessionToken.isNullOrBlank()) {
            "$TLS_PREFIX$tlsFingerprint"
        } else {
            "$TLS_PREFIX$tlsFingerprint$SESSION_SEPARATOR$sessionToken"
        }
    }

    fun encodeHttpRelayEnvelope(sessionToken: String?): String =
        if (sessionToken.isNullOrBlank()) {
            HTTP_PREFIX
        } else {
            "$HTTP_PREFIX$SESSION_SEPARATOR$sessionToken"
        }

    fun decodeRelayAuth(envelope: String): PanelRelayAuth {
        if (envelope.startsWith(TLS_PREFIX)) {
            val body = envelope.removePrefix(TLS_PREFIX)
            val sepIndex = body.indexOf(SESSION_SEPARATOR)
            val rawFp = if (sepIndex >= 0) body.substring(0, sepIndex) else body
            if (!PcControlTls.isValidFingerprint(rawFp)) {
                return PanelRelayAuth(transportScheme = null, tlsFingerprint = null, sessionToken = null)
            }
            val rawToken = if (sepIndex >= 0) {
                body.substring(sepIndex + SESSION_SEPARATOR.length).trim()
            } else {
                ""
            }
            return PanelRelayAuth(
                transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
                tlsFingerprint = rawFp,
                sessionToken = validateToken(rawToken),
            )
        }
        if (envelope == HTTP_PREFIX || envelope.startsWith("$HTTP_PREFIX$SESSION_SEPARATOR")) {
            val rawToken = if (envelope.length > HTTP_PREFIX.length) {
                envelope.removePrefix("$HTTP_PREFIX$SESSION_SEPARATOR").trim()
            } else {
                ""
            }
            return PanelRelayAuth(
                transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTP,
                tlsFingerprint = null,
                sessionToken = validateToken(rawToken),
            )
        }
        return PanelRelayAuth(transportScheme = null, tlsFingerprint = null, sessionToken = null)
    }

    private fun validateToken(rawToken: String): String? = rawToken.takeIf {
        it.isNotEmpty() &&
            it.length <= MAX_TOKEN_CHARS &&
            it.none { ch -> ch.isISOControl() || ch.isWhitespace() }
    }
}

/**
 * Pure-JVM pairing and per-client session authenticator for the LAN panel.
 *
 * Security properties:
 * - Atomic single-use pairing-code redemption inside a caller-owned
 *   synchronized/transactional critical section ([redeemAtomically]).
 * - Per-window brute-force attempt limit enforced atomically with constant-time
 *   code comparison (`PcControlCrypto.constantTimeEquals`).
 * - High-entropy 256-bit bearer tokens (`lkp_<base64url>`), hashed with SHA-256
 *   at rest and compared in constant time.
 * - Explicit expiration ([PcControlTransport.PANEL_SESSION_TTL_MS]) and
 *   revocation (per-session revoke, logout, revoke-all, transport generation
 *   rotation, TLS transport identity changes, and security mode changes).
 */
object PcControlPanelSessionAuthenticator {
    const val TOKEN_PREFIX = "lkp_"
    private const val MIN_TOKEN_CHARS = 36
    private const val MAX_TOKEN_CHARS = 128

    /**
     * Executes pairing validation, attempt accounting, single-use consumption,
     * and hashed session creation inside [transaction]. Callers MUST hold their
     * store lock for the entire duration of this call.
     */
    fun redeemAtomically(
        rawCode: String,
        rawClientName: String,
        tlsFingerprint: String,
        nowMs: Long,
        transaction: PanelPairingTransaction,
        transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        random: SecureRandom = SecureRandom(),
        maxAttempts: Int = PcControlTransport.MAX_PAIRING_ATTEMPTS,
        sessionTtlMs: Long = PcControlTransport.PANEL_SESSION_TTL_MS,
    ): PanelPairOutcome {
        val normalizedScheme = when (transportScheme) {
            PcControlPanelSecurityConfig.SCHEME_HTTPS -> {
                if (!PcControlTls.isValidFingerprint(tlsFingerprint)) {
                    return PanelPairOutcome.Rejected(
                        status = 403,
                        errorCode = "panel_tls_required",
                        message = "Encrypted HTTPS transport is required before pairing.",
                        auditSubject = "panel_pair:no_tls",
                    )
                }
                PcControlPanelSecurityConfig.SCHEME_HTTPS
            }
            PcControlPanelSecurityConfig.SCHEME_HTTP -> PcControlPanelSecurityConfig.SCHEME_HTTP
            else -> return PanelPairOutcome.Rejected(
                status = 403,
                errorCode = "panel_tls_required",
                message = "Unsupported transport mode for pairing.",
                auditSubject = "panel_pair:bad_transport",
            )
        }
        val boundFingerprint = if (normalizedScheme == PcControlPanelSecurityConfig.SCHEME_HTTPS) {
            tlsFingerprint
        } else {
            ""
        }
        val window = transaction.readWindow()
        if (window == null || window.code.isBlank() || window.expiresAtEpochMs <= nowMs) {
            return PanelPairOutcome.Rejected(
                status = 403,
                errorCode = "panel_pairing_closed",
                message = "No pairing code is active on the phone. Open Linkora -> Settings -> Server Management and generate one.",
                auditSubject = "panel_pair:closed",
            )
        }
        if (window.attempts >= maxAttempts) {
            return PanelPairOutcome.Rejected(
                status = 429,
                errorCode = "panel_pairing_locked",
                message = "Too many pairing attempts. Generate a fresh pairing code on the phone.",
                auditSubject = "panel_pair:locked",
            )
        }
        val nextAttempts = window.attempts + 1
        val normalizedInput = PcControlPairing.normalizeCode(rawCode)
        val normalizedActive = PcControlPairing.normalizeCode(window.code)
        val matches = PcControlPairing.isValidCode(normalizedInput) &&
            PcControlCrypto.constantTimeEquals(normalizedInput, normalizedActive)
        if (!matches) {
            transaction.writeAttempts(nextAttempts)
            return if (nextAttempts >= maxAttempts) {
                PanelPairOutcome.Rejected(
                    status = 429,
                    errorCode = "panel_pairing_locked",
                    message = "Too many pairing attempts. Generate a fresh pairing code on the phone.",
                    auditSubject = "panel_pair:locked",
                )
            } else {
                PanelPairOutcome.Rejected(
                    status = 403,
                    errorCode = "panel_pairing_invalid",
                    message = "That pairing code does not match the code shown on the phone.",
                    auditSubject = "panel_pair:invalid",
                )
            }
        }
        val transportId = transaction.ensureTransportId()
        if (transportId.isBlank()) {
            return PanelPairOutcome.Rejected(
                status = 500,
                errorCode = "panel_internal",
                message = "The phone could not initialize panel session state.",
                auditSubject = "panel_pair:no_transport",
            )
        }
        val cleanName = sanitizeClientName(rawClientName)
        val sessionId = PcControlCrypto.randomToken(random, 12)
        val rawToken = "$TOKEN_PREFIX${PcControlCrypto.randomToken(random, 32)}"
        val session = PcControlPanelSession(
            sessionId = sessionId,
            tokenHash = PcControlCrypto.sha256Hex(rawToken),
            clientName = cleanName,
            transportId = transportId,
            tlsFingerprint = boundFingerprint,
            transportScheme = normalizedScheme,
            createdAtEpochMs = nowMs,
            expiresAtEpochMs = nowMs + sessionTtlMs,
            lastSeenAtEpochMs = nowMs,
            revoked = false,
        )
        if (!transaction.commitPairedSessionAndConsumeWindow(session)) {
            return PanelPairOutcome.Rejected(
                status = 500,
                errorCode = "panel_internal",
                message = "The phone could not save the paired browser session.",
                auditSubject = "panel_pair:save_failed",
            )
        }
        return PanelPairOutcome.Paired(session = session, sessionToken = rawToken)
    }

    fun authenticate(
        rawToken: String?,
        currentTransportId: String,
        currentTlsFingerprint: String,
        lookupByHash: (String) -> PcControlPanelSession?,
        nowMs: Long,
        currentTransportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        touchSession: (String, Long) -> Unit = { _, _ -> },
    ): PanelSessionValidation {
        if (rawToken.isNullOrBlank()) return PanelSessionValidation.Missing
        if (!rawToken.startsWith(TOKEN_PREFIX) ||
            rawToken.length !in MIN_TOKEN_CHARS..MAX_TOKEN_CHARS ||
            rawToken.any { it.isISOControl() || it.isWhitespace() }
        ) {
            return PanelSessionValidation.Invalid
        }
        val hash = PcControlCrypto.sha256Hex(rawToken)
        val session = lookupByHash(hash) ?: return PanelSessionValidation.Invalid
        val transportIdentityMatches = when (currentTransportScheme) {
            PcControlPanelSecurityConfig.SCHEME_HTTPS ->
                session.transportScheme == PcControlPanelSecurityConfig.SCHEME_HTTPS &&
                    PcControlTls.isValidFingerprint(currentTlsFingerprint) &&
                    PcControlTls.isValidFingerprint(session.tlsFingerprint) &&
                    PcControlCrypto.constantTimeEquals(session.tlsFingerprint, currentTlsFingerprint)
            PcControlPanelSecurityConfig.SCHEME_HTTP ->
                session.transportScheme == PcControlPanelSecurityConfig.SCHEME_HTTP &&
                    session.tlsFingerprint.isEmpty()
            else -> false
        }
        if (session.revoked ||
            currentTransportId.isBlank() ||
            !PcControlCrypto.constantTimeEquals(session.transportId, currentTransportId) ||
            !transportIdentityMatches
        ) {
            return PanelSessionValidation.Revoked(session.sessionId)
        }
        if (session.isExpired(nowMs)) {
            return PanelSessionValidation.Expired(session.sessionId)
        }
        touchSession(session.sessionId, nowMs)
        return PanelSessionValidation.Valid(session)
    }

    fun sanitizeClientName(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\p{Cntrl}]"), "")
            .trim()
            .take(PcControlTransport.MAX_CLIENT_NAME_CHARS)
        return cleaned.ifEmpty { "LAN browser" }
    }
}
