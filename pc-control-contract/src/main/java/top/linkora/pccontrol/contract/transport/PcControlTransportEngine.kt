package top.linkora.pccontrol.contract.transport

import top.linkora.pccontrol.contract.PcControlFormatException
import java.security.SecureRandom

/** One entry of the app-side audit trail. Never carries secrets or raw log text. */
data class PcControlAuditEvent(
    val type: String,
    val outcome: String,
    val subject: String,
    val detail: String,
    val atEpochMs: Long,
)

object PcControlAuditTypes {
    const val PAIRING_OPENED = "pairing_opened"
    const val PAIRING_SUCCEEDED = "pairing_succeeded"
    const val PAIRING_REJECTED = "pairing_rejected"
    const val CLIENT_REMOVED = "client_removed"
    const val TRANSPORT_STARTED = "transport_started"
    const val TRANSPORT_STOPPED = "transport_stopped"
    const val READ = "endpoint_read"
    const val COMMAND = "management_command"
    const val REJECTED = "request_rejected"
    const val SESSION_EXPIRED = "session_expired"
    const val REVOKED = "access_revoked"
}

object PcControlAuditOutcomes {
    const val OK = "ok"
    const val DENIED = "denied"
    const val ERROR = "error"
}

/** State the transport engine needs from the main app. */
interface PcControlTransportServices {
    fun sessionBinding(nowMs: Long): PcControlRequestAuth.SessionBinding

    /** Active one-time pairing code, or null when no pairing window is open. */
    fun activePairingCode(nowMs: Long): String?

    /** Called after a pairing request was checked; returns false when attempts are exhausted. */
    fun notePairingAttempt(succeeded: Boolean, nowMs: Long): Boolean

    fun clientSecret(clientId: String): ByteArray?

    fun clientCapabilities(clientId: String): Set<String> = PcControlTransportCapability.ALL.toSet()

    fun savePairedClient(clientId: String, clientName: String, secret: ByteArray, nowMs: Long): Boolean

    fun markClientSeen(clientId: String, nowMs: Long) {}

    fun closePairingWindow() {}

    fun snapshot(nowMs: Long): PcControlSnapshot

    /**
     * Runs one allow-listed management command and reports what happened.
     * The default keeps every read-only installation safe: no action runs.
     */
    fun manage(commandId: String, nowMs: Long): PcControlManagementOutcome =
        PcControlManagementOutcome.unavailable("Management is not available on this build.")

    fun audit(event: PcControlAuditEvent)

    fun nowMs(): Long
}

/**
 * The phone side of the transport: pairs clients, authenticates requests and
 * answers read-only endpoints. It holds no sockets, so it can be exercised
 * directly in JVM tests and reused by the broker.
 */
class PcControlTransportEngine(
    private val services: PcControlTransportServices,
    private val replayGuard: PcControlReplayGuard = PcControlReplayGuard(),
    private val rateLimiter: PcControlRateLimiter = PcControlRateLimiter(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val codec = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)

    fun handle(request: PcControlHttpRequest): PcControlHttpResponse =
        try {
            when (request.path) {
                PAIRING_PATH -> pair(request)
                in PcControlPaths.READ_ONLY -> read(request)
                in PcControlPaths.MANAGEMENT -> manage(request)
                else -> reject(404, PcControlTransportErrors.NOT_FOUND)
            }
        } catch (error: PcControlFormatException) {
            reject(400, PcControlTransportErrors.MALFORMED)
        } catch (error: PcControlCryptoException) {
            reject(401, PcControlTransportErrors.UNAUTHORIZED)
        } catch (error: Exception) {
            reject(500, PcControlTransportErrors.INTERNAL)
        }

    private fun pair(request: PcControlHttpRequest): PcControlHttpResponse {
        val now = services.nowMs()
        if (request.method != "POST") return reject(405, PcControlTransportErrors.METHOD_NOT_ALLOWED)
        val session = services.sessionBinding(now)
        if (!session.enabled) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "disabled")
            return reject(401, PcControlTransportErrors.DISABLED)
        }
        if (session.sessionId.isEmpty() || session.expiresAtEpochMs <= now) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "expired")
            return reject(401, PcControlTransportErrors.EXPIRED_SESSION)
        }
        val code = services.activePairingCode(now)
        if (code == null) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "no_window")
            return reject(401, PcControlTransportErrors.PAIRING_CLOSED)
        }
        if (!rateLimiter.allow("pair:${request.remoteAddress}", now)) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "ip_rate_limited")
            return reject(429, PcControlTransportErrors.PAIRING_RATE_LIMITED)
        }
        val fields = codec.decode(request.body)
        if (fields["kind"] != PcControlPairing.PAIR_REQUEST_KIND) {
            return reject(400, PcControlTransportErrors.MALFORMED)
        }
        val clientId = fields.requireString("clientId")
        val clientName = fields.requireString("clientName")
        val clientPublic = fields.requireString("clientPublic")
        val timestampMs = fields.requireString("ts").toLongOrNull()
            ?: return reject(400, PcControlTransportErrors.MALFORMED)
        val nonce = fields.requireString("nonce")
        val proof = fields.requireString("proof")

        if (!PcControlPairing.isValidClientName(clientName) ||
            clientId.length !in 8..64 ||
            nonce.length !in 8..64
        ) {
            return reject(400, PcControlTransportErrors.MALFORMED)
        }
        if (kotlin.math.abs(now - timestampMs) > PcControlTransport.CLOCK_SKEW_MS) {
            return reject(401, PcControlTransportErrors.STALE_TIMESTAMP)
        }
        val pairingKey = PcControlPairing.pairingKey(code)
        val expected = PcControlPairing.requestProof(
            pairingKey,
            clientId,
            clientName,
            clientPublic,
            timestampMs,
            nonce,
        )
        val proofMatches = PcControlCrypto.constantTimeEquals(expected, proof)
        if (!services.notePairingAttempt(proofMatches, now)) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "rate_limited")
            return reject(429, PcControlTransportErrors.PAIRING_RATE_LIMITED)
        }
        if (!proofMatches) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "bad_code")
            return reject(401, PcControlTransportErrors.PAIRING_DENIED)
        }
        if (!replayGuard.accept("pair:$clientId", nonce, timestampMs, now)) {
            return reject(409, PcControlTransportErrors.REPLAY)
        }
        val result = PcControlPairing.phoneHandshake(random, code, clientId, clientPublic, nonce)
        if (!services.savePairedClient(clientId, clientName, result.deviceSecret, now)) {
            audit(PcControlAuditTypes.PAIRING_REJECTED, PcControlAuditOutcomes.DENIED, "limit")
            return reject(403, PcControlTransportErrors.UNAVAILABLE)
        }
        services.closePairingWindow()
        audit(PcControlAuditTypes.PAIRING_SUCCEEDED, PcControlAuditOutcomes.OK, clientName)
        val payload = codec.encode(
            buildMap {
                put("kind", PcControlPairing.PAIR_ACK_KIND)
                put("clientId", clientId)
                put("serverId", result.serverId)
                put("serverPublic", result.serverPublic)
                put("nonce", nonce)
                put("proof", result.ackProof)
                // The PC presents this on every later request; a revoke rotates it.
                put("sessionId", services.sessionBinding(now).sessionId)
            },
        )
        return PcControlHttpResponse(200, payload.toByteArray(Charsets.UTF_8))
    }

    private fun read(request: PcControlHttpRequest): PcControlHttpResponse {
        if (request.method != "GET") return reject(405, PcControlTransportErrors.METHOD_NOT_ALLOWED)
        val allowed = when (val authorization = authorize(request)) {
            is Authorization.Denied -> return authorization.response
            is Authorization.Allowed -> authorization
        }
        val capabilities = services.clientCapabilities(allowed.envelope.clientId)
        if (PcControlTransportCapability.READ_ONLY_STATUS !in capabilities) {
            audit(
                PcControlAuditTypes.REJECTED,
                PcControlAuditOutcomes.DENIED,
                "${allowed.envelope.clientId}/cap:${request.path}",
            )
            val errorJson = PcControlJson.obj(
                "error" to PcControlJson.string(PcControlTransportErrors.CAPABILITY_DENIED),
                "message" to PcControlJson.string("This paired PC does not hold status.readonly capability."),
            )
            val sealed = PcControlEnvelopes.sealResponse(allowed.secret, allowed.envelope, 403, errorJson)
            return sealedResponse(allowed, 403, sealed)
        }
        services.markClientSeen(allowed.envelope.clientId, allowed.nowMs)
        val snapshot = services.snapshot(allowed.nowMs)
        val rendered = PcControlEndpoints.render(
            path = request.path,
            query = request.query,
            snapshot = snapshot,
            capabilities = capabilities,
            currentClientId = allowed.envelope.clientId,
        )
        val sealed = PcControlEnvelopes.sealResponse(allowed.secret, allowed.envelope, 200, rendered)
        audit(
            PcControlAuditTypes.READ,
            PcControlAuditOutcomes.OK,
            "${allowed.envelope.clientId}/${request.path}",
        )
        return sealedResponse(allowed, 200, sealed)
    }

    /**
     * Runs exactly one allow-listed command. The PC addresses a fixed path, not
     * an argument, so it cannot name another project, runtime, file or process.
     */
    private fun manage(request: PcControlHttpRequest): PcControlHttpResponse {
        if (request.method != "POST") return reject(405, PcControlTransportErrors.METHOD_NOT_ALLOWED)
        val allowed = when (val authorization = authorize(request)) {
            is Authorization.Denied -> return authorization.response
            is Authorization.Allowed -> authorization
        }
        val command = PcControlManagement.forPath(request.path)
            ?: return reject(404, PcControlTransportErrors.NOT_FOUND)
        services.markClientSeen(allowed.envelope.clientId, allowed.nowMs)
        val capabilities = services.clientCapabilities(allowed.envelope.clientId)
        if (PcControlTransportCapability.MANAGE_SERVERS !in capabilities) {
            audit(
                PcControlAuditTypes.REJECTED,
                PcControlAuditOutcomes.DENIED,
                "${allowed.envelope.clientId}/cap:${command.id}",
            )
            val outcome = PcControlManagementOutcome.unavailable(
                "This paired PC has read-only access on the phone.",
            )
            val rendered = PcControlManagement.render(
                command,
                outcome,
                allowed.nowMs,
                errorCode = PcControlTransportErrors.CAPABILITY_DENIED,
            )
            val sealed = PcControlEnvelopes.sealResponse(allowed.secret, allowed.envelope, 403, rendered)
            return sealedResponse(allowed, 403, sealed)
        }
        val outcome = services.manage(command.id, allowed.nowMs)
        val status = if (outcome.accepted) 200 else 409
        val rendered = PcControlManagement.render(command, outcome, allowed.nowMs)
        val sealed = PcControlEnvelopes.sealResponse(allowed.secret, allowed.envelope, status, rendered)
        audit(
            PcControlAuditTypes.COMMAND,
            if (outcome.accepted) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
            "${allowed.envelope.clientId}/${command.id}",
        )
        return sealedResponse(allowed, status, sealed)
    }

    private sealed interface Authorization {
        class Denied(val response: PcControlHttpResponse) : Authorization
        class Allowed(
            val envelope: PcControlTransportRequest,
            val secret: ByteArray,
            val nowMs: Long,
        ) : Authorization
    }

    /** Every endpoint other than pairing passes through the same checks. */
    private fun authorize(request: PcControlHttpRequest): Authorization {
        val now = services.nowMs()
        val session = services.sessionBinding(now)
        val token = request.headers[HEADER_REQUEST].orEmpty()
        if (token.isEmpty()) return Authorization.Denied(reject(401, PcControlTransportErrors.UNAUTHORIZED))
        val envelope = decodeFromHeader(token)
        if (envelope.method != request.method || envelope.path != request.path) {
            return Authorization.Denied(reject(401, PcControlTransportErrors.UNAUTHORIZED))
        }
        val secret = services.clientSecret(envelope.clientId)
            ?: return Authorization.Denied(reject(401, PcControlTransportErrors.UNAUTHORIZED))
        val decision = PcControlRequestAuth.verify(
            request = envelope,
            storedSecret = secret,
            session = session,
            nowMs = now,
            replayGuard = replayGuard,
            rateLimiter = rateLimiter,
        )
        return when (decision) {
            is PcControlRequestAuth.Decision.Denied -> {
                val status = when (decision.code) {
                    PcControlTransportErrors.MALFORMED -> 400
                    PcControlTransportErrors.RATE_LIMITED -> 429
                    PcControlTransportErrors.DISABLED,
                    PcControlTransportErrors.EXPIRED_SESSION,
                    -> 403
                    PcControlTransportErrors.REPLAY,
                    PcControlTransportErrors.STALE_TIMESTAMP,
                    -> 409
                    else -> 401
                }
                when (decision.code) {
                    PcControlTransportErrors.EXPIRED_SESSION ->
                        audit(PcControlAuditTypes.SESSION_EXPIRED, PcControlAuditOutcomes.DENIED, "session")
                    PcControlTransportErrors.UNAUTHORIZED -> Unit
                    else ->
                        audit(PcControlAuditTypes.REJECTED, PcControlAuditOutcomes.DENIED, decision.code)
                }
                val payload = codec.encode(
                    mapOf(
                        "kind" to "response",
                        "clientId" to envelope.clientId,
                        "nonce" to envelope.nonce,
                        "status" to status.toString(),
                        "error" to decision.code,
                    ),
                )
                Authorization.Denied(PcControlHttpResponse(status, payload.toByteArray(Charsets.UTF_8)))
            }
            is PcControlRequestAuth.Decision.Allowed ->
                Authorization.Allowed(envelope, secret, now)
        }
    }

    private fun sealedResponse(
        allowed: Authorization.Allowed,
        status: Int,
        sealed: PcControlEnvelopes.SealedResponse,
    ): PcControlHttpResponse {
        val payload = PcControlEnvelopes.encodeResponse(
            clientId = allowed.envelope.clientId,
            nonce = allowed.envelope.nonce,
            status = status,
            error = null,
            sealed = sealed,
        )
        return PcControlHttpResponse(status, payload.toByteArray(Charsets.UTF_8))
    }

    private fun decodeFromHeader(token: String): PcControlTransportRequest =
        PcControlEnvelopes.decodeRequestHeader(token)

    private fun reject(status: Int, error: String): PcControlHttpResponse {
        val payload = codec.encode(
            mapOf("kind" to "error", "status" to status.toString(), "error" to error),
        )
        return PcControlHttpResponse(status, payload.toByteArray(Charsets.UTF_8))
    }

    private fun audit(type: String, outcome: String, subject: String) {
        services.audit(
            PcControlAuditEvent(
                type = type,
                outcome = outcome,
                subject = PcControlRedaction.message(subject, 80),
                detail = "",
                atEpochMs = services.nowMs(),
            ),
        )
    }

    companion object {
        const val PAIRING_PATH = "/v1/pair"

        /** Lower-case header that carries the signed request envelope. */
        const val HEADER_REQUEST = "x-linkora-request"
    }
}
