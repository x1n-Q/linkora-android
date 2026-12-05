package top.linkora.pccontrol.contract.transport

import top.linkora.pccontrol.contract.PcControlFields
import top.linkora.pccontrol.contract.PcControlFormatException

/**
 * Authentication of one transport request.
 *
 * A request carries the client id, the Phase 2 session id, method, path, a
 * millisecond timestamp, a single-use nonce and an HMAC-SHA256 proof over all
 * of those fields keyed with the device secret established at pairing. The
 * server rejects stale timestamps, replays, unknown clients, revoked clients,
 * expired sessions and clients that exceed the request rate, in that order.
 * Response bodies are sealed with a per-request AES-GCM key derived from the
 * same secret, so the reply is both confidential and authenticated back to the
 * client.
 */
object PcControlRequestAuth {
    const val PROOF_TAG = "pct/req/1"
    const val RESPONSE_KEY_TAG = "pct/resp-key/1"
    const val RESPONSE_IV_TAG = "pct/resp-iv/1"
    const val RESPONSE_PROOF_TAG = "pct/resp/1"

    fun canonical(
        clientId: String,
        sessionId: String,
        method: String,
        path: String,
        timestampMs: Long,
        nonce: String,
    ): String = listOf(
        PROOF_TAG,
        clientId,
        sessionId,
        method,
        path,
        timestampMs.toString(),
        nonce,
    ).joinToString("\n")

    fun proof(
        secret: ByteArray,
        clientId: String,
        sessionId: String,
        method: String,
        path: String,
        timestampMs: Long,
        nonce: String,
    ): String = PcControlCrypto.hmacBase64(
        secret,
        canonical(clientId, sessionId, method, path, timestampMs, nonce),
    )

    fun responseKey(secret: ByteArray, clientId: String, nonce: String): ByteArray =
        PcControlCrypto.hmac(secret, "$RESPONSE_KEY_TAG\n$clientId\n$nonce".toByteArray())

    fun responseIv(secret: ByteArray, clientId: String, nonce: String): ByteArray =
        PcControlCrypto.hmac(secret, "$RESPONSE_IV_TAG\n$clientId\n$nonce".toByteArray())
            .copyOf(PcControlCrypto.GCM_IV_BYTES)

    fun responseProof(secret: ByteArray, clientId: String, nonce: String, status: Int, body: String): String =
        PcControlCrypto.hmacBase64(
            secret,
            listOf(
                RESPONSE_PROOF_TAG,
                clientId,
                nonce,
                status.toString(),
                PcControlCrypto.sha256Hex(body),
            ).joinToString("\n"),
        )

    /** What the broker knows about the approved Phase 2 session. */
    data class SessionBinding(
        val sessionId: String,
        val enabled: Boolean,
        val expiresAtEpochMs: Long,
    )

    sealed interface Decision {
        data class Allowed(val responseKey: ByteArray, val responseIv: ByteArray) : Decision
        data class Denied(val code: String) : Decision
    }

    /**
     * Verifies a decoded request against the stored device secret and session.
     *
     * @param storedSecret secret for [PcControlTransportRequest.clientId], or
     *   null when the client is unknown or revoked.
     */
    fun verify(
        request: PcControlTransportRequest,
        storedSecret: ByteArray?,
        session: SessionBinding,
        nowMs: Long,
        replayGuard: PcControlReplayGuard,
        rateLimiter: PcControlRateLimiter,
    ): Decision {
        if (!session.enabled) return Decision.Denied(PcControlTransportErrors.DISABLED)
        if (request.nonce.length !in 8..64 || request.clientId.length !in 8..64) {
            return Decision.Denied(PcControlTransportErrors.MALFORMED)
        }
        if (storedSecret == null || storedSecret.size != PcControlCrypto.SECRET_BYTES) {
            return Decision.Denied(PcControlTransportErrors.UNAUTHORIZED)
        }
        // Authenticate the caller before checking session binding or expiry so an
        // unauthenticated peer cannot provoke a terminal expired-session reply.
        val expected = proof(
            storedSecret,
            request.clientId,
            request.sessionId,
            request.method,
            request.path,
            request.timestampMs,
            request.nonce,
        )
        if (!PcControlCrypto.constantTimeEquals(expected, request.proof)) {
            return Decision.Denied(PcControlTransportErrors.UNAUTHORIZED)
        }
        if (session.sessionId.isEmpty()) {
            return Decision.Denied(PcControlTransportErrors.EXPIRED_SESSION)
        }
        if (!PcControlCrypto.constantTimeEquals(session.sessionId, request.sessionId)) {
            return Decision.Denied(PcControlTransportErrors.EXPIRED_SESSION)
        }
        if (session.expiresAtEpochMs <= nowMs) {
            return Decision.Denied(PcControlTransportErrors.EXPIRED_SESSION)
        }
        if (kotlin.math.abs(nowMs - request.timestampMs) > PcControlTransport.CLOCK_SKEW_MS) {
            return Decision.Denied(PcControlTransportErrors.STALE_TIMESTAMP)
        }
        if (!replayGuard.accept(request.clientId, request.nonce, request.timestampMs, nowMs)) {
            return Decision.Denied(PcControlTransportErrors.REPLAY)
        }
        if (!rateLimiter.allow(request.clientId, nowMs)) {
            return Decision.Denied(PcControlTransportErrors.RATE_LIMITED)
        }
        return Decision.Allowed(
            responseKey = responseKey(storedSecret, request.clientId, request.nonce),
            responseIv = responseIv(storedSecret, request.clientId, request.nonce),
        )
    }
}

/** A decoded `pct/1` request, already bounded by the HTTP layer. */
data class PcControlTransportRequest(
    val clientId: String,
    val sessionId: String,
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val timestampMs: Long,
    val nonce: String,
    val proof: String,
)

/**
 * Remembers recently used nonces per client so a captured request cannot be
 * replayed. Bounded both per client and by the clock-skew window.
 */
class PcControlReplayGuard(
    private val windowMs: Long = PcControlTransport.CLOCK_SKEW_MS * 2,
    private val maxPerClient: Int = PcControlTransport.MAX_NONCES_PER_CLIENT,
) {
    private val seen = LinkedHashMap<String, LinkedHashMap<String, Long>>()

    @Synchronized
    fun accept(clientId: String, nonce: String, timestampMs: Long, nowMs: Long): Boolean {
        if (nonce.isEmpty() || nonce.length > 64) return false
        prune(nowMs)
        val entries = seen.getOrPut(clientId) { LinkedHashMap() }
        if (entries.containsKey(nonce)) return false
        entries[nonce] = timestampMs
        while (entries.size > maxPerClient) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
        return true
    }

    @Synchronized
    fun trackedClients(): Int = seen.size

    private fun prune(nowMs: Long) {
        val cutoff = nowMs - windowMs
        val iterator = seen.values.iterator()
        while (iterator.hasNext()) {
            val entries = iterator.next()
            entries.entries.removeAll { it.value < cutoff }
            if (entries.isEmpty()) iterator.remove()
        }
    }
}

/**
 * Token bucket per client: [PcControlTransport.RATE_CAPACITY] requests, refilled
 * over [PcControlTransport.RATE_REFILL_WINDOW_MS].
 */
class PcControlRateLimiter(
    private val capacity: Int = PcControlTransport.RATE_CAPACITY,
    private val refillTokens: Int = PcControlTransport.RATE_REFILL_TOKENS,
    private val refillWindowMs: Long = PcControlTransport.RATE_REFILL_WINDOW_MS,
) {
    private class Bucket(var tokens: Double, var updatedAt: Long)

    private val buckets = HashMap<String, Bucket>()

    @Synchronized
    fun allow(clientId: String, nowMs: Long): Boolean {
        val bucket = buckets.getOrPut(clientId) { Bucket(capacity.toDouble(), nowMs) }
        val elapsed = nowMs - bucket.updatedAt
        if (elapsed > 0) {
            bucket.tokens = minOf(
                capacity.toDouble(),
                bucket.tokens + elapsed.toDouble() * refillTokens / refillWindowMs,
            )
            bucket.updatedAt = nowMs
        }
        if (bucket.tokens < 1.0) return false
        bucket.tokens -= 1.0
        return true
    }

    @Synchronized
    fun reset() = buckets.clear()
}

/** Envelope codec for paired requests and sealed responses. */
object PcControlEnvelopes {
    private val encoder = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)

    /**
     * Carries a request envelope in an HTTP header.
     *
     * The envelope itself is multi-line, which an HTTP header value cannot be,
     * so the header carries its base64url form. Both the phone and the PC use
     * this encoding, and the relay between the extension and the app passes the
     * header value through unchanged.
     */
    fun encodeRequestHeader(request: PcControlTransportRequest): String =
        PcControlCrypto.base64(encodeRequest(request).toByteArray(Charsets.UTF_8))

    fun decodeRequestHeader(token: String): PcControlTransportRequest {
        if (token.isEmpty()) throw PcControlFormatException("Missing transport token.")
        val bytes = try {
            PcControlCrypto.fromBase64(token)
        } catch (error: PcControlCryptoException) {
            throw PcControlFormatException("The transport token is not base64url.")
        }
        return decodeRequest(String(bytes, Charsets.UTF_8))
    }

    fun encodeRequest(request: PcControlTransportRequest): String = encoder.encode(
        buildMap {
            put("kind", "request")
            put("clientId", request.clientId)
            put("sessionId", request.sessionId)
            put("method", request.method)
            put("path", request.path)
            request.query["limit"]?.let { put("limit", it) }
            request.query["source"]?.let { put("source", it) }
            put("ts", request.timestampMs.toString())
            put("nonce", request.nonce)
            put("proof", request.proof)
        },
    )

    fun decodeRequest(payload: String): PcControlTransportRequest {
        val fields = encoder.decode(payload)
        if (fields["kind"] != "request") {
            throw PcControlFormatException("Not a transport request.")
        }
        val query = buildMap {
            fields["limit"]?.let { put("limit", it) }
            fields["source"]?.let { put("source", it) }
        }
        return PcControlTransportRequest(
            clientId = fields.requireString("clientId"),
            sessionId = fields.requireString("sessionId"),
            method = fields.requireString("method"),
            path = fields.requireString("path"),
            query = query,
            timestampMs = fields.requireString("ts").toLongOrNull()
                ?: throw PcControlFormatException("Malformed timestamp."),
            nonce = fields.requireString("nonce"),
            proof = fields.requireString("proof"),
        )
    }

    /** Seals [plaintext] for a request nonce and returns cipher + mutual proof. */
    fun sealResponse(
        secret: ByteArray,
        request: PcControlTransportRequest,
        status: Int,
        plaintext: String,
    ): SealedResponse {
        val iv = PcControlRequestAuth.responseIv(secret, request.clientId, request.nonce)
        val key = PcControlRequestAuth.responseKey(secret, request.clientId, request.nonce)
        val cipher = PcControlCrypto.base64(
            PcControlCrypto.seal(key, iv, plaintext.toByteArray(Charsets.UTF_8)),
        )
        return SealedResponse(
            cipher = cipher,
            serverProof = PcControlRequestAuth.responseProof(
                secret,
                request.clientId,
                request.nonce,
                status,
                cipher,
            ),
        )
    }

    /** Client-side counterpart of [sealResponse]; verifies the mutual proof. */
    fun openResponse(
        secret: ByteArray,
        request: PcControlTransportRequest,
        status: Int,
        cipher: String,
        serverProof: String,
    ): String {
        val expected = PcControlRequestAuth.responseProof(
            secret,
            request.clientId,
            request.nonce,
            status,
            cipher,
        )
        if (!PcControlCrypto.constantTimeEquals(expected, serverProof)) {
            throw PcControlCryptoException("Response proof did not verify.")
        }
        val iv = PcControlRequestAuth.responseIv(secret, request.clientId, request.nonce)
        val key = PcControlRequestAuth.responseKey(secret, request.clientId, request.nonce)
        val plaintext = PcControlCrypto.open(key, iv, PcControlCrypto.fromBase64(cipher))
        return String(plaintext, Charsets.UTF_8)
    }

    fun encodeResponse(
        clientId: String,
        nonce: String,
        status: Int,
        error: String?,
        sealed: SealedResponse?,
    ): String = encoder.encode(
        buildMap {
            put("kind", "response")
            put("clientId", clientId)
            put("nonce", nonce)
            put("status", status.toString())
            error?.let { put("error", it) }
            sealed?.let {
                put("cipher", it.cipher)
                put("serverProof", it.serverProof)
            }
        },
    )

    class SealedResponse(val cipher: String, val serverProof: String)
}

/** Minimal `pct/1` codec: header line, then one `key=value` per line. */
class PcControlEnvelopeCodec(
    private val header: String,
    private val maxChars: Int = PcControlTransport.MAX_RESPONSE_BYTES,
) {
    private val keyPattern = Regex("[A-Za-z][A-Za-z0-9]*(?:[._-][A-Za-z0-9]+)*")

    fun encode(fields: Map<String, String>): String {
        val payload = buildString {
            append(header)
            fields.forEach { (key, value) ->
                require(keyPattern.matches(key)) { "Invalid envelope field name." }
                append('\n').append(key).append('=').append(escape(value))
            }
        }
        require(payload.length <= maxChars) {
            "Envelope exceeds the transport size limit."
        }
        return payload
    }

    fun decode(payload: String): PcControlFields {
        if (payload.length > maxChars) {
            throw PcControlFormatException("Envelope exceeds the transport size limit.")
        }
        val lines = payload.split('\n')
        if (lines.firstOrNull() != header) {
            throw PcControlFormatException("Unsupported envelope format.")
        }
        val values = LinkedHashMap<String, String>(lines.size)
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) {
                if (index == lines.lastIndex) continue
                throw PcControlFormatException("Envelope contains an empty field.")
            }
            val separator = line.indexOf('=')
            if (separator <= 0) throw PcControlFormatException("Envelope field is malformed.")
            val key = line.substring(0, separator)
            if (!keyPattern.matches(key)) throw PcControlFormatException("Invalid field name.")
            if (values.containsKey(key)) throw PcControlFormatException("Duplicate field.")
            values[key] = unescape(line.substring(separator + 1))
        }
        return PcControlFields(values)
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '=' -> append("\\=")
                else -> append(character)
            }
        }
    }

    private fun unescape(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character != '\\') {
                result.append(character)
                index += 1
                continue
            }
            if (index + 1 >= value.length) throw PcControlFormatException("Dangling escape.")
            when (value[index + 1]) {
                '\\' -> result.append('\\')
                'n' -> result.append('\n')
                'r' -> result.append('\r')
                '=' -> result.append('=')
                else -> throw PcControlFormatException("Unsupported escape.")
            }
            index += 2
        }
        return result.toString()
    }
}
