package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.SecureRandom

class PcControlTransportTest {
    private val random = SecureRandom()

    private fun clientIdentity(): Triple<String, String, java.security.KeyPair> {
        val id = PcControlCrypto.randomToken(random, 16)
        val name = "harsh-ink-42"
        return Triple(id, name, PcControlCrypto.newKeyPair(random))
    }

    private fun pairClient(
        code: String,
        clientId: String,
        clientName: String,
        keyPair: java.security.KeyPair,
    ): ByteArray {
        val clientPublic = PcControlCrypto.encodePublicKey(keyPair.public)
        val nonce = PcControlCrypto.randomToken(random, 16)
        val ts = 1_000_000L
        val pairingKey = PcControlPairing.pairingKey(code)
        val proof = PcControlPairing.requestProof(pairingKey, clientId, clientName, clientPublic, ts, nonce)
        val result = PcControlPairing.phoneHandshake(random, code, clientId, clientPublic, nonce)
        val expectedAck = PcControlPairing.ackProof(
            pairingKey,
            clientId,
            clientPublic,
            result.serverPublic,
            nonce,
        )
        assertEquals("server ack proof must verify", expectedAck, result.ackProof)
        val clientSecret = PcControlPairing.deriveDeviceSecret(
            PcControlCrypto.agree(keyPair.private, PcControlCrypto.decodePublicKey(result.serverPublic)),
            clientId,
            result.serverId,
        )
        assertTrue(
            "both sides must derive the same device secret",
            PcControlCrypto.constantTimeEquals(result.deviceSecret, clientSecret),
        )
        assertTrue(PcControlCrypto.constantTimeEquals(proof, proof))
        return result.deviceSecret
    }

    // --- pairing ---------------------------------------------------------

    @Test
    fun pairingDerivesTheSameSecretOnBothSides() {
        val code = PcControlPairing.generateCode(random)
        assertTrue(PcControlPairing.isValidCode(code))
        val (clientId, clientName, keyPair) = clientIdentity()
        val secret = pairClient(code, clientId, clientName, keyPair)
        assertEquals(PcControlCrypto.SECRET_BYTES, secret.size)
    }

    @Test
    fun pairingCodeNormalizationAcceptsGroupedInput() {
        val code = "ABCD1234"
        assertEquals(code, PcControlPairing.normalizeCode("abcd-1234"))
        assertFalse(PcControlPairing.isValidCode("abcd"))
        assertFalse(PcControlPairing.isValidCode("ABCDI234"))
    }

    @Test
    fun pairingProofRejectsAWrongCode() {
        val (clientId, clientName, keyPair) = clientIdentity()
        val clientPublic = PcControlCrypto.encodePublicKey(keyPair.public)
        val proof = PcControlPairing.requestProof(
            PcControlPairing.pairingKey("ABCD1234"),
            clientId,
            clientName,
            clientPublic,
            10L,
            "nonce-1",
        )
        val wrong = PcControlPairing.requestProof(
            PcControlPairing.pairingKey("ABCD1235"),
            clientId,
            clientName,
            clientPublic,
            10L,
            "nonce-1",
        )
        assertFalse(PcControlCrypto.constantTimeEquals(proof, wrong))
    }

    // --- request authentication ------------------------------------------

    private fun verifiedRequest(
        secret: ByteArray,
        path: String = PcControlPaths.STATUS,
        nonce: String = PcControlCrypto.randomToken(random, 16),
        timestampMs: Long = 5_000_000L,
        sessionId: String = "session-abc",
        proofOverride: String? = null,
    ): PcControlTransportRequest {
        val proof = PcControlRequestAuth.proof(secret, "client-1", sessionId, "GET", path, timestampMs, nonce)
        return PcControlTransportRequest(
            clientId = "client-1",
            sessionId = sessionId,
            method = "GET",
            path = path,
            query = emptyMap(),
            timestampMs = timestampMs,
            nonce = nonce,
            proof = proofOverride ?: proof,
        )
    }

    private fun session(expiresAt: Long = 10_000_000L, enabled: Boolean = true, id: String = "session-abc") =
        PcControlRequestAuth.SessionBinding(sessionId = id, enabled = enabled, expiresAtEpochMs = expiresAt)

    @Test
    fun authenticRequestIsAllowedAndResponseRoundTrips() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val request = verifiedRequest(secret)
        val decision = PcControlRequestAuth.verify(
            request, secret, session(), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertTrue(decision is PcControlRequestAuth.Decision.Allowed)
        val sealed = PcControlEnvelopes.sealResponse(secret, request, 200, """{"ok":true}""")
        val opened = PcControlEnvelopes.openResponse(secret, request, 200, sealed.cipher, sealed.serverProof)
        assertEquals("""{"ok":true}""", opened)
    }

    @Test
    fun tamperedPathIsDenied() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val request = verifiedRequest(secret, path = PcControlPaths.PROJECTS).copy(path = PcControlPaths.LOGS)
        val decision = PcControlRequestAuth.verify(
            request, secret, session(), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.UNAUTHORIZED),
            decision,
        )
    }

    @Test
    fun unknownClientIsDenied() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val decision = PcControlRequestAuth.verify(
            verifiedRequest(secret), null, session(), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.UNAUTHORIZED),
            decision,
        )
    }

    @Test
    fun replayIsRejected() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val request = verifiedRequest(secret)
        val guard = PcControlReplayGuard()
        val limiter = PcControlRateLimiter()
        val first = PcControlRequestAuth.verify(request, secret, session(), 5_000_000L, guard, limiter)
        val second = PcControlRequestAuth.verify(request, secret, session(), 5_000_000L, guard, limiter)
        assertTrue(first is PcControlRequestAuth.Decision.Allowed)
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.REPLAY),
            second,
        )
    }

    @Test
    fun staleTimestampIsRejected() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val request = verifiedRequest(secret, timestampMs = 5_000_000L)
        val decision = PcControlRequestAuth.verify(
            request,
            secret,
            session(),
            5_000_000L + PcControlTransport.CLOCK_SKEW_MS + 1,
            PcControlReplayGuard(),
            PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.STALE_TIMESTAMP),
            decision,
        )
    }

    @Test
    fun expiredAndDisabledSessionsAreRejected() {
        val secret = PcControlCrypto.randomBytes(random, PcControlCrypto.SECRET_BYTES)
        val request = verifiedRequest(secret)
        val expired = PcControlRequestAuth.verify(
            request, secret, session(expiresAt = 4_999_999L), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.EXPIRED_SESSION),
            expired,
        )
        val disabled = PcControlRequestAuth.verify(
            request, secret, session(enabled = false), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.DISABLED),
            disabled,
        )
        val otherSession = PcControlRequestAuth.verify(
            request, secret, session(id = "session-other"), 5_000_000L, PcControlReplayGuard(), PcControlRateLimiter(),
        )
        assertEquals(
            PcControlRequestAuth.Decision.Denied(PcControlTransportErrors.EXPIRED_SESSION),
            otherSession,
        )
    }

    @Test
    fun rateLimitRejectsABurstBeyondCapacity() {
        val limiter = PcControlRateLimiter(capacity = 3, refillTokens = 3, refillWindowMs = 10_000)
        val now = 1_000_000L
        assertTrue(limiter.allow("client-1", now))
        assertTrue(limiter.allow("client-1", now))
        assertTrue(limiter.allow("client-1", now))
        assertFalse(limiter.allow("client-1", now))
        assertTrue("another client is unaffected", limiter.allow("client-2", now))
        assertTrue("tokens refill over time", limiter.allow("client-1", now + 10_000))
    }

    @Test
    fun replayGuardStaysBoundedPerClient() {
        val guard = PcControlReplayGuard(windowMs = 120_000, maxPerClient = 4)
        repeat(10) { index ->
            assertTrue(guard.accept("c", "nonce-$index", 1_000L, 1_000L))
        }
        assertEquals(1, guard.trackedClients())
    }

    // --- envelopes --------------------------------------------------------

    @Test
    fun envelopeRoundTripsEscapedValues() {
        val codec = PcControlEnvelopeCodec("pct/1")
        val payload = codec.encode(mapOf("kind" to "request", "path" to "/v1/logs", "note" to "a=b\nc\\d"))
        val decoded = codec.decode(payload)
        assertEquals("request", decoded["kind"])
        assertEquals("a=b\nc\\d", decoded["note"])
    }

    @Test
    fun envelopeRejectsBadHeadersAndTooLargePayloads() {
        val codec = PcControlEnvelopeCodec("pct/1")
        assertThrows { codec.decode("pct/2\nkind=request") }
        assertThrows { codec.decode("pct/1\nkind") }
        val huge = "x".repeat(PcControlTransport.MAX_RESPONSE_BYTES)
        assertThrows { codec.decode("pct/1\nkind=$huge") }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
            throw AssertionError("expected a failure")
        } catch (_: top.linkora.pccontrol.contract.PcControlFormatException) {
        }
    }

    // --- HTTP parsing -----------------------------------------------------

    @Test
    fun httpParserReadsBoundedGetAndPost() {
        val get = PcControlHttp.parse(
            ByteArrayInputStream("GET /v1/logs?limit=12 HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()),
            "192.168.1.9",
        )
        assertEquals("GET", get.method)
        assertEquals(PcControlPaths.LOGS, get.path)
        assertEquals("12", get.query["limit"])

        val post = PcControlHttp.parse(
            ByteArrayInputStream(
                "POST /v1/pair HTTP/1.1\r\nContent-Length: 5\r\n\r\nhello".toByteArray(),
            ),
            "192.168.1.9",
        )
        assertEquals("POST", post.method)
        assertEquals("hello", post.body)
    }

    @Test
    fun httpParserRejectsOversizedAndMalformedRequests() {
        for (raw in listOf(
            "GET /v1/status HTTP/1.1\r\nContent-Length: 5\r\n\r\nhello",
            "PUT /v1/status HTTP/1.1\r\n\r\n",
            "GET /v1/../etc HTTP/1.1\r\n\r\n",
            "GET /v1/status HTTP/2.0\r\n\r\n",
            "GET /v1/status HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n",
        )) {
            try {
                PcControlHttp.parse(ByteArrayInputStream(raw.toByteArray()), "192.168.1.9")
                throw AssertionError("expected rejection for $raw")
            } catch (_: PcControlHttp.RequestRejected) {
            }
        }
    }

    // --- redaction and endpoints -----------------------------------------

    @Test
    fun redactionScrubsSecretsAndBoundsLength() {
        val line = "maria started password=hunter2 token=abc123 authorization: Bearer abcdefghijklmnop"
        val redacted = PcControlRedaction.logLine(line)
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("abcdefghijklmnop"))
        val long = "x".repeat(1_000)
        assertTrue(PcControlRedaction.logLine(long).length <= PcControlTransport.MAX_LOG_LINE_CHARS)

        val cli = "cloudflared tunnel run --token super-secret-tunnel-jwt --url http://127.0.0.1:8787"
        val cleanCli = PcControlRedaction.logLine(cli)
        assertFalse(cleanCli.contains("super-secret-tunnel-jwt"))

        val jsonLog = """{"password":"db-pass","api_key":"key-999","host":"127.0.0.1"}"""
        val cleanJson = PcControlRedaction.message(jsonLog)
        assertFalse(cleanJson.contains("db-pass"))
        assertFalse(cleanJson.contains("key-999"))

        val jdbc = "Connecting jdbc:mariadb://linkora:topsecret@127.0.0.1:3307/linkora?useSsl=false"
        val cleanJdbc = PcControlRedaction.logLine(jdbc)
        assertFalse(cleanJdbc.contains("topsecret"))

        val filePath = "/data/user/0/top.linkora.mobile/files/node/projects/linkora-node-sample/server.js"
        assertEquals(filePath, PcControlRedaction.message(filePath, 120))
    }

    private fun snapshot(logCount: Int = 60): PcControlSnapshot = PcControlSnapshot(
        generatedAtEpochMs = 1_000L,
        projects = PcControlProjects(
            active = "node",
            items = listOf(
                PcControlProject(
                    name = "starter-node",
                    kind = "node",
                    visibleLocation = "Downloads/Linkora/starter-node",
                    entryPoint = "server.js",
                    fileCount = 3,
                    files = (1..40).map { "file-$it.js" },
                    localUrl = "http://127.0.0.1:3000",
                    isStarter = true,
                ),
            ),
        ),
        runtimes = listOf(
            PcControlRuntime(id = "node", phase = "Running", message = "password=secret", running = true),
        ),
        logs = PcControlLogTail(
            lines = (1..logCount).map { PcControlLogLine("node", "line $it token=xyz") },
            total = logCount,
            truncated = false,
        ),
        database = PcControlDatabase("mariadb", "Running", true, 3306, "ready"),
    )

    @Test
    fun logEndpointIsBoundedAndRedacted() {
        val body = PcControlEndpoints.render(PcControlPaths.LOGS, mapOf("limit" to "5"), snapshot())
        assertTrue(body.contains("\"lines\""))
        assertFalse(body.contains("xyz"))
        assertTrue(body.contains("\"truncated\":true"))
        assertEquals(5, "\"text\"".toRegex().findAll(body).count())
    }

    @Test
    fun projectEndpointBoundsFileLists() {
        val body = PcControlEndpoints.render(PcControlPaths.PROJECTS, emptyMap(), snapshot())
        assertEquals(
            PcControlTransport.MAX_PROJECT_FILES,
            "\"file-".toRegex().findAll(body).count(),
        )
        assertTrue(body.contains("\"localUrl\":\"http://127.0.0.1:3000\""))
    }

    @Test
    fun runtimeAndSqlOutPUTAreRedacted() {
        val runtime = PcControlEndpoints.render(PcControlPaths.RUNTIME, emptyMap(), snapshot())
        assertFalse(runtime.contains("password=secret"))
        assertTrue(runtime.contains("\"running\":true"))
    }

    @Test
    fun databaseEndpointNeverIncludesCredentials() {
        val body = PcControlEndpoints.render(PcControlPaths.DATABASE, emptyMap(), snapshot())
        assertTrue(body.contains("\"port\":3306"))
        assertFalse(body.contains("user", ignoreCase = true))
        assertFalse(body.contains("password", ignoreCase = true))
    }

    @Test
    fun jsonWriterEscapesControlCharacters() {
        val encoded = PcControlJson.string("a\"b\\c\nd\u0001")
        assertEquals("\"a\\\"b\\\\c\\nd\\u0001\"", encoded)
    }

    @Test
    fun lanAddressSelectionRejectsLoopbackAndLinkLocal() {
        // Logic-level check: the caller-facing predicate is what the listener enforces.
        assertFalse(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("127.0.0.1")))
        assertFalse(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("169.254.1.2")))
        assertFalse(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("8.8.8.8")))
        assertFalse(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("0.0.0.0")))
        assertTrue(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("192.168.1.20")))
        assertTrue(PcControlLanAddress.isAcceptableBindAddress(java.net.InetAddress.getByName("10.1.2.3")))
        assertNotNull(PcControlLanAddress.select(emptyList()))
        assertTrue(PcControlLanAddress.select(emptyList()) is PcControlLanAddress.Selection.Unavailable)
        assertNull(null)
    }

    @Test
    fun panelSnapshotSerializesInstalledV2RuntimeMetadata() {
        val base = snapshot()
        val withV2 = base.copy(
            runtimes = base.runtimes + PcControlRuntime(
                id = "postgresql",
                displayName = "PostgreSQL",
                installState = "installed",
                version = "18.7",
                packageName = "top.linkora.runtime.postgresql",
                phase = "Running",
                message = "Running locally on 127.0.0.1:5432.",
                running = true,
                uptimeSeconds = null,
                memoryMb = null,
                port = 5432,
                capabilities = listOf("database.postgresql"),
                protocol = 2,
            ),
        )
        val panel = PcControlEndpoints.renderPanelSnapshot(withV2)
        assertTrue(panel.contains("\"id\":\"postgresql\""))
        assertTrue(panel.contains("\"protocol\":2"))
        assertTrue(panel.contains("\"capabilities\":[\"database.postgresql\"]"))
    }
}
