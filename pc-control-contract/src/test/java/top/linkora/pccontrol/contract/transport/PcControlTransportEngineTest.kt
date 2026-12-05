package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList

class PcControlTransportEngineTest {
    private val random = SecureRandom()

    // ------------------------------------------------------------------
    // Test doubles
    // ------------------------------------------------------------------

    private class FakeServices : PcControlTransportServices {
        var code: String? = "ABCD1234"
        var enabled = true
        var sessionId = "session-1"
        var expiresAt = Long.MAX_VALUE
        var now = 1_000_000L
        val secrets = HashMap<String, ByteArray>()
        val clients = HashMap<String, String>()
        val capabilities = HashMap<String, Set<String>>()
        val seen = ArrayList<String>()
        var closePairingCount = 0
        val audit = CopyOnWriteArrayList<PcControlAuditEvent>()
        var attempts = 0

        override fun sessionBinding(nowMs: Long) =
            PcControlRequestAuth.SessionBinding(sessionId, enabled, expiresAt)

        override fun activePairingCode(nowMs: Long): String? = code

        override fun notePairingAttempt(succeeded: Boolean, nowMs: Long): Boolean {
            attempts += 1
            return attempts <= PcControlTransport.MAX_PAIRING_ATTEMPTS
        }

        override fun clientSecret(clientId: String): ByteArray? = secrets[clientId]

        override fun clientCapabilities(clientId: String): Set<String> =
            capabilities[clientId] ?: PcControlTransportCapability.ALL.toSet()

        override fun savePairedClient(
            clientId: String,
            clientName: String,
            secret: ByteArray,
            nowMs: Long,
        ): Boolean {
            secrets[clientId] = secret
            clients[clientId] = clientName
            return true
        }

        override fun markClientSeen(clientId: String, nowMs: Long) {
            seen += clientId
        }

        override fun closePairingWindow() {
            closePairingCount += 1
            code = null
        }

        override fun snapshot(nowMs: Long) = PcControlSnapshot(
            generatedAtEpochMs = nowMs,
            projects = PcControlProjects(
                active = "node",
                items = listOf(
                    PcControlProject(
                        "starter-node", "node", "Downloads/Linkora/starter-node",
                        "server.js", 2, listOf("server.js", "package.json"),
                        "http://127.0.0.1:3000", true,
                    ),
                ),
            ),
            runtimes = listOf(PcControlRuntime("node", "Running", "Server ready", true)),
            logs = PcControlLogTail(
                listOf(PcControlLogLine("node", "listening on 3000")),
                total = 1,
                truncated = false,
            ),
            database = PcControlDatabase("mariadb", "Stopped", false, null, "not started"),
        )

        override fun audit(event: PcControlAuditEvent) {
            audit += event
        }

        override fun nowMs(): Long = now
    }

    private class PairedClient(
        val clientId: String,
        val name: String,
        val keyPair: KeyPair,
        val secret: ByteArray,
    )

    private fun engineHttpRequest(
        method: String,
        path: String,
        requestEnvelope: String = "",
        query: Map<String, String> = emptyMap(),
        body: String = "",
    ) = PcControlHttpRequest(
        method = method,
        path = path,
        query = query,
        headers = if (requestEnvelope.isEmpty()) emptyMap() else mapOf(
            PcControlTransportEngine.HEADER_REQUEST to requestEnvelope,
        ),
        body = body,
        remoteAddress = "192.168.1.30",
    )

    private fun pairRequest(
        code: String,
        clientId: String,
        name: String,
        clientPublic: String,
        timestampMs: Long,
        nonce: String,
    ): String = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).encode(
        mapOf(
            "kind" to "pair",
            "clientId" to clientId,
            "clientName" to name,
            "clientPublic" to clientPublic,
            "ts" to timestampMs.toString(),
            "nonce" to nonce,
            "proof" to PcControlPairing.requestProof(
                PcControlPairing.pairingKey(code), clientId, name, clientPublic, timestampMs, nonce,
            ),
        ),
    )

    private fun enginePair(
        engine: PcControlTransportEngine,
        services: FakeServices,
        code: String = "ABCD1234",
        name: String = "dev-laptop",
    ): Pair<PairedClient, PcControlHttpResponse> {
        val clientId = PcControlCrypto.randomToken(random, 16)
        val keyPair = PcControlCrypto.newKeyPair(random)
        val clientPublic = PcControlCrypto.encodePublicKey(keyPair.public)
        val nonce = PcControlCrypto.randomToken(random, 16)
        val response = engine.handle(
            engineHttpRequest(
                "POST",
                PcControlTransportEngine.PAIRING_PATH,
                body = pairRequest(code, clientId, name, clientPublic, services.now, nonce),
            ),
        )
        if (response.status != 200) {
            return PairedClient(clientId, name, keyPair, ByteArray(0)) to response
        }
        val ack = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
            .decode(String(response.body, Charsets.UTF_8))
        val serverPublic = ack.requireString("serverPublic")
        val expected = PcControlPairing.ackProof(
            PcControlPairing.pairingKey(code), clientId, clientPublic, serverPublic, nonce,
        )
        assertEquals("the phone must prove it knows the pairing code", expected, ack.requireString("proof"))
        val secret = PcControlPairing.deriveDeviceSecret(
            PcControlCrypto.agree(keyPair.private, PcControlCrypto.decodePublicKey(serverPublic)),
            clientId,
            ack.requireString("serverId"),
        )
        return PairedClient(clientId, name, keyPair, secret) to response
    }

    private fun signed(
        client: PairedClient,
        path: String,
        timestampMs: Long,
        nonce: String = PcControlCrypto.randomToken(random, 16),
        sessionId: String = "session-1",
    ): String = PcControlEnvelopes.encodeRequestHeader(
        PcControlTransportRequest(
            clientId = client.clientId,
            sessionId = sessionId,
            method = "GET",
            path = path,
            query = emptyMap(),
            timestampMs = timestampMs,
            nonce = nonce,
            proof = PcControlRequestAuth.proof(
                client.secret, client.clientId, sessionId, "GET", path, timestampMs, nonce,
            ),
        ),
    )

    private fun openRead(response: PcControlHttpResponse, client: PairedClient, path: String, nonce: String, ts: Long): String {
        val envelope = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
            .decode(String(response.body, Charsets.UTF_8))
        assertEquals("200", envelope.requireString("status"))
        val request = PcControlTransportRequest(
            client.clientId, "session-1", "GET", path, emptyMap(), ts, nonce, "",
        )
        return PcControlEnvelopes.openResponse(
            client.secret,
            request,
            200,
            envelope.requireString("cipher"),
            envelope.requireString("serverProof"),
        )
    }

    // ------------------------------------------------------------------
    // Engine behaviour
    // ------------------------------------------------------------------

    @Test
    fun pairingThenEveryReadOnlyEndpointReturnsSealedData() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, pairing) = enginePair(engine, services)
        assertEquals(200, pairing.status)
        assertNotNull(services.clientSecret(client.clientId))
        assertTrue(services.audit.any { it.type == PcControlAuditTypes.PAIRING_SUCCEEDED })

        val expectations = mapOf(
            PcControlPaths.STATUS to listOf("\"kind\":\"linkora-status\"", "\"projectCount\":1"),
            PcControlPaths.PROJECTS to listOf("\"starter-node\"", "\"localUrl\":\"http://127.0.0.1:3000\""),
            PcControlPaths.RUNTIME to listOf("\"phase\":\"Running\"", "\"running\":true"),
            PcControlPaths.LOGS to listOf("\"listening on 3000\""),
            PcControlPaths.DATABASE to listOf("\"engine\":\"mariadb\"", "\"port\":null"),
        )
        for ((path, needles) in expectations) {
            val nonce = PcControlCrypto.randomToken(random, 16)
            val response = engine.handle(
                engineHttpRequest("GET", path, signed(client, path, services.now, nonce)),
            )
            assertEquals("$path must answer 200", 200, response.status)
            val json = openRead(response, client, path, nonce, services.now)
            needles.forEach { needle ->
                assertTrue("$path payload is missing $needle in $json", json.contains(needle))
            }
            assertFalse("sealed body must not appear in cleartext", String(response.body).contains("listening"))
        }
        assertEquals(
            5,
            services.audit.count { it.type == PcControlAuditTypes.READ && it.outcome == PcControlAuditOutcomes.OK },
        )
    }

    @Test
    fun wrongPairingCodeIsRejectedWithoutPersistingAClient() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, response) = enginePair(engine, services, code = "ZZZZ9999")
        assertEquals(401, response.status)
        assertNull(services.clientSecret(client.clientId))
        assertTrue(services.audit.any { it.type == PcControlAuditTypes.PAIRING_REJECTED })
    }

    @Test
    fun closedPairingWindowAndDisabledStateAreRejected() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        services.code = null
        assertEquals(401, enginePair(engine, services).second.status)
        services.code = "ABCD1234"
        services.enabled = false
        assertEquals(401, enginePair(engine, services).second.status)
    }

    @Test
    fun requestsAreRejectedAfterRevocationExpiryAndForUnknownClients() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, _) = enginePair(engine, services)

        val unknown = PairedClient("not-paired-client", "x", client.keyPair, client.secret)
        assertEquals(
            401,
            engine.handle(
                engineHttpRequest("GET", PcControlPaths.STATUS, signed(unknown, PcControlPaths.STATUS, services.now)),
            ).status,
        )

        services.enabled = false
        assertEquals(
            403,
            engine.handle(
                engineHttpRequest("GET", PcControlPaths.STATUS, signed(client, PcControlPaths.STATUS, services.now)),
            ).status,
        )
        assertTrue(services.audit.any { it.type == PcControlAuditTypes.REJECTED })

        services.enabled = true
        services.expiresAt = services.now - 1
        val expired = engine.handle(
            engineHttpRequest("GET", PcControlPaths.STATUS, signed(client, PcControlPaths.STATUS, services.now)),
        )
        assertEquals(403, expired.status)
        assertTrue(services.audit.any { it.type == PcControlAuditTypes.SESSION_EXPIRED })
    }

    @Test
    fun replayedAndStaleRequestsAreRejected() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, _) = enginePair(engine, services)
        val nonce = PcControlCrypto.randomToken(random, 16)
        val envelope = signed(client, PcControlPaths.STATUS, services.now, nonce)
        assertEquals(200, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, envelope)).status)
        assertEquals(409, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, envelope)).status)

        val stale = signed(client, PcControlPaths.PROJECTS, services.now - PcControlTransport.CLOCK_SKEW_MS - 5)
        assertEquals(409, engine.handle(engineHttpRequest("GET", PcControlPaths.PROJECTS, stale)).status)
    }

    @Test
    fun tamperedProofAndMismatchedPathAreRejected() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, _) = enginePair(engine, services)
        val withBadProof = PcControlEnvelopes.encodeRequestHeader(
            PcControlTransportRequest(
                client.clientId, "session-1", "GET", PcControlPaths.STATUS, emptyMap(),
                services.now, PcControlCrypto.randomToken(random, 16), "AAAA",
            ),
        )
        assertEquals(401, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, withBadProof)).status)

        val forProjects = signed(client, PcControlPaths.PROJECTS, services.now)
        assertEquals(401, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, forProjects)).status)
    }

    @Test
    fun burstBeyondTheRateLimitIsRejected() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(
            services,
            rateLimiter = PcControlRateLimiter(capacity = 3, refillTokens = 3, refillWindowMs = 60_000),
            random = random,
        )
        val (client, _) = enginePair(engine, services)
        val statuses = (1..5).map {
            engine.handle(
                engineHttpRequest("GET", PcControlPaths.STATUS, signed(client, PcControlPaths.STATUS, services.now)),
            ).status
        }
        assertEquals(listOf(200, 200, 200, 429, 429), statuses)
    }

    @Test
    fun malformedOversizedAndUnsupportedRequestsAreRejected() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, _) = enginePair(engine, services)

        assertEquals(400, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, "pct/1\nkind=reques")).status)
        assertEquals(404, engine.handle(engineHttpRequest("GET", "/v1/secrets", "x")).status)
        assertEquals(405, engine.handle(engineHttpRequest("POST", PcControlPaths.STATUS)).status)
        val hugeNonce = signed(client, PcControlPaths.LOGS, services.now, "n".repeat(400))
        assertEquals(400, engine.handle(engineHttpRequest("GET", PcControlPaths.LOGS, hugeNonce)).status)
    }

    @Test
    fun pairingAttemptsAreBounded() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val statuses = (1..7).map { enginePair(engine, services, code = "ZZZZ9999").second.status }
        assertTrue(statuses.take(5).all { it == 401 })
        assertEquals(429, statuses.last())
    }

    // ------------------------------------------------------------------
    // Real socket end-to-end (the same code the extension runs)
    // ------------------------------------------------------------------

    private class RawResponse(val status: Int, val body: String)

    private fun rawRequest(host: String, port: Int, method: String, path: String, header: String?, body: String?): RawResponse {
        Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress(host, port), 2_000)
            socket.soTimeout = 3_000
            val payload = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                header?.let { append("X-Linkora-Request: ").append(it).append("\r\n") }
                body?.let {
                    append("Content-Type: application/x-pc-control\r\n")
                    append("Content-Length: ").append(it.toByteArray().size).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
                body?.let { append(it) }
            }
            socket.getOutputStream().apply {
                write(payload.toByteArray(Charsets.UTF_8))
                flush()
            }
            val raw = ByteArrayOutputStream()
            val buffer = ByteArray(1_024)
            while (true) {
                val count = try {
                    socket.getInputStream().read(buffer)
                } catch (_: java.io.IOException) {
                    -1
                }
                if (count < 0) break
                raw.write(buffer, 0, count)
            }
            val text = raw.toString(Charsets.UTF_8.name())
            val split = text.indexOf("\r\n\r\n")
            val head = text.substring(0, split)
            val status = head.lineSequence().first().split(' ')[1].toInt()
            return RawResponse(status, text.substring(split + 4))
        }
    }

    @Test
    fun socketEndToEndPairsAndServesSealedStatusOnTheLanAddress() {
        val selection = PcControlLanAddress.select()
        assumeTrue("no private LAN address on this machine", selection is PcControlLanAddress.Selection.Available)
        val address = (selection as PcControlLanAddress.Selection.Available).address
        val services = FakeServices()
        services.now = System.currentTimeMillis()
        val engine = PcControlTransportEngine(services, random = random)
        val server = PcControlHttpServer(
            PcControlHttpHandler { request -> engine.handle(request) },
            port = 0,
        )
        assertTrue(server.start(address))
        try {
            assertEquals(address.hostAddress, server.boundAddress?.hostAddress)
            val clientId = PcControlCrypto.randomToken(random, 16)
            val keyPair = PcControlCrypto.newKeyPair(random)
            val clientPublic = PcControlCrypto.encodePublicKey(keyPair.public)
            val nonce = PcControlCrypto.randomToken(random, 16)
            val pairingBody = pairRequest(
                "ABCD1234", clientId, "dev-laptop", clientPublic, services.now, nonce,
            )
            val pairing = rawRequest(
                address.hostAddress, server.boundPort, "POST",
                PcControlTransportEngine.PAIRING_PATH, null, pairingBody,
            )
            assertEquals(200, pairing.status)
            val ack = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).decode(pairing.body)
            val secret = PcControlPairing.deriveDeviceSecret(
                PcControlCrypto.agree(
                    keyPair.private,
                    PcControlCrypto.decodePublicKey(ack.requireString("serverPublic")),
                ),
                clientId,
                ack.requireString("serverId"),
            )
            val readNonce = PcControlCrypto.randomToken(random, 16)
            val envelope = PcControlEnvelopes.encodeRequestHeader(
                PcControlTransportRequest(
                    clientId, "session-1", "GET", PcControlPaths.RUNTIME, emptyMap(),
                    services.now, readNonce,
                    PcControlRequestAuth.proof(
                        secret, clientId, "session-1", "GET", PcControlPaths.RUNTIME, services.now, readNonce,
                    ),
                ),
            )
            val runtimeResponse = rawRequest(
                address.hostAddress, server.boundPort, "GET", PcControlPaths.RUNTIME, envelope, null,
            )
            assertEquals(200, runtimeResponse.status)
            val sealedEnvelope = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
                .decode(runtimeResponse.body)
            val json = PcControlEnvelopes.openResponse(
                secret,
                PcControlTransportRequest(
                    clientId, "session-1", "GET", PcControlPaths.RUNTIME, emptyMap(),
                    services.now, readNonce, "",
                ),
                sealedEnvelope.requireString("status").toInt(),
                sealedEnvelope.requireString("cipher"),
                sealedEnvelope.requireString("serverProof"),
            )
            assertTrue(json.contains("\"runtimes\""))
            assertTrue(json.contains("\"Server ready\""))

            val replay = rawRequest(
                address.hostAddress, server.boundPort, "GET", PcControlPaths.RUNTIME, envelope, null,
            )
            assertEquals(409, replay.status)
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun listenerRefusesLoopbackAndAnyAddressBinds() {
        val engine = PcControlTransportEngine(FakeServices(), random = random)
        val server = PcControlHttpServer(PcControlHttpHandler { request -> engine.handle(request) }, port = 0)
        for (bad in listOf("127.0.0.1", "0.0.0.0", "8.8.8.8")) {
            val failed = try {
                server.start(InetAddress.getByName(bad))
                false
            } catch (_: PcControlHttpServer.BindException) {
                true
            }
            assertTrue("$bad must be refused", failed)
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun forgedSessionMismatchOrExpiredProbeIsUnauthorizedAndDoesNotTriggerTerminalExpiry() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)
        val (client, _) = enginePair(engine, services)

        // Attack 1: wrong HMAC proof paired with a bogus sessionId must fail as 401 unauthorized,
        // NOT 401/403 sessionId/expiry that lets a LAN attacker spoof terminal state.
        val forgedMismatch = PcControlEnvelopes.encodeRequestHeader(
            PcControlTransportRequest(
                client.clientId,
                "wrong-session-id",
                "GET",
                PcControlPaths.STATUS,
                emptyMap(),
                services.now,
                PcControlCrypto.randomToken(random, 16),
                "forged-proof",
            ),
        )
        assertEquals(401, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, forgedMismatch)).status)
        assertFalse(services.seen.contains(client.clientId))

        // Attack 2: wrong HMAC proof even after session expiration must not emit SESSION_EXPIRED audit.
        services.expiresAt = services.now - 1
        val forgedExpired = PcControlEnvelopes.encodeRequestHeader(
            PcControlTransportRequest(
                client.clientId,
                services.sessionId,
                "GET",
                PcControlPaths.STATUS,
                emptyMap(),
                services.now,
                PcControlCrypto.randomToken(random, 16),
                "forged-proof",
            ),
        )
        assertEquals(401, engine.handle(engineHttpRequest("GET", PcControlPaths.STATUS, forgedExpired)).status)
        assertFalse(services.audit.any { it.type == PcControlAuditTypes.SESSION_EXPIRED })
        assertFalse(services.seen.contains(client.clientId))
    }

    @Test
    fun pairingClosesWindowOnSuccessAndMalformedInputDoesNotBurnAttempts() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, random = random)

        // Malformed pairing input fails 400 before counting as a brute-force attempt.
        val malformed = engine.handle(
            engineHttpRequest("POST", PcControlTransportEngine.PAIRING_PATH, body = "pct/1\nkind=pair\nclientId=x\nclientName=ok\nclientPublic=pub\nts=1000000\nnonce=12345678\nproof=p"),
        )
        assertEquals(400, malformed.status)
        assertEquals(0, services.attempts)

        val (client, ok) = enginePair(engine, services)
        assertEquals(200, ok.status)
        assertEquals(1, services.closePairingCount)
        assertNull(services.code)
        assertNotNull(services.clientSecret(client.clientId))

        // Second pairing fails because window closed immediately.
        assertEquals(401, enginePair(engine, services).second.status)
    }

    @Test
    fun readOnlyCapabilityClientCanReadTelemetryButCannotManageServers() {
        val services = FakeServices()
        var manageCalled = false
        val servicesWithCap = object : PcControlTransportServices by services {
            override fun manage(commandId: String, nowMs: Long): PcControlManagementOutcome {
                manageCalled = true
                return PcControlManagementOutcome(true, "node", "started")
            }
        }
        val engine = PcControlTransportEngine(servicesWithCap, random = random)
        val (client, _) = enginePair(engine, services)
        services.capabilities[client.clientId] = setOf(PcControlTransportCapability.READ_ONLY_STATUS)

        val statusNonce = PcControlCrypto.randomToken(random, 16)
        val statusRes = engine.handle(
            engineHttpRequest("GET", PcControlPaths.STATUS, signed(client, PcControlPaths.STATUS, services.now, statusNonce)),
        )
        assertEquals(200, statusRes.status)
        val statusJson = openRead(statusRes, client, PcControlPaths.STATUS, statusNonce, services.now)
        assertTrue(statusJson.contains(PcControlTransportCapability.READ_ONLY_STATUS))
        assertFalse(statusJson.contains(PcControlTransportCapability.MANAGE_SERVERS))

        val cmdNonce = PcControlCrypto.randomToken(random, 16)
        val cmdEnvelope = PcControlEnvelopes.encodeRequestHeader(
            PcControlTransportRequest(
                client.clientId, services.sessionId, "POST", PcControlPaths.SERVER_START, emptyMap(),
                services.now, cmdNonce,
                PcControlRequestAuth.proof(
                    client.secret, client.clientId, services.sessionId, "POST", PcControlPaths.SERVER_START, services.now, cmdNonce,
                ),
            ),
        )
        val cmdRes = engine.handle(engineHttpRequest("POST", PcControlPaths.SERVER_START, cmdEnvelope))
        assertEquals(403, cmdRes.status)
        assertFalse(manageCalled)
    }

    @Test
    fun extendedPhoneEndpointsRenderBoundedAndSourceFilteredData() {
        val richSnapshot = PcControlSnapshot(
            generatedAtEpochMs = 1_000L,
            projects = PcControlProjects(active = "node", items = emptyList()),
            runtimes = emptyList(),
            logs = PcControlLogTail(
                lines = listOf(
                    PcControlLogLine("node", "node booted"),
                    PcControlLogLine("database", "mariadb listening"),
                ),
                total = 2,
                truncated = false,
            ),
            database = PcControlDatabase("mariadb", "Stopped", false, null, "idle"),
            overview = PcControlOverview(
                deviceModel = "Pixel 8",
                manufacturer = "Google",
                androidVersion = "Android 15",
                sdkInt = 35,
                abis = listOf("arm64-v8a"),
                appVersion = "0.7.0",
                appVersionCode = 11,
                appUptimeSeconds = 60,
                ramTotalBytes = 8_000_000_000,
                ramAvailableBytes = 4_000_000_000,
                ramLowMemory = false,
                storageTotalBytes = 64_000_000_000,
                storageAvailableBytes = 32_000_000_000,
                batteryPercent = 90,
                batteryCharging = true,
                batteryTemperatureC = 30.2,
                thermalStatus = "none",
                activeProjectName = "Linkora Node Sample",
                activeProjectKind = "node",
                activeServerRunning = true,
                hostingAccess = "device_only",
                localNetworkUrl = null,
                tunnelState = "stopped",
                tunnelHostname = null,
                pairedClientsCount = 1,
                nonRootScope = PcControlSnapshot.DEFAULT_PROCESS_SCOPE_NOTE,
            ),
            processes = listOf(
                PcControlProcess(1234, 1, "linkora-app", "top.linkora.mobile", "sleeping", 10, 4096, 60, "top.linkora.mobile"),
            ),
            storage = PcControlStorage(64L, 32L, 32L, 10L, 2L, 0L, 4L, 1L, 0L, "Stats scope"),
            network = PcControlNetwork(
                hostingAccess = "device_only",
                bindHost = "127.0.0.1",
                localNetworkUrl = null,
                activeTransport = "wifi",
                interfaces = listOf(PcControlNetworkInterface("wlan0", "192.168.1.50", null, true, true)),
                ports = listOf(PcControlPortBinding(8787, "TCP/HTTP", "project-node", "127.0.0.1", true, "loopback")),
                tunnelState = "stopped",
                tunnelHostname = null,
                scopeNote = "SELinux non-root scope",
            ),
            events = listOf(PcControlAuditEvent("pairing_succeeded", "ok", "dev-pc", "", 1_000L)),
            devices = PcControlDeviceInfo(
                extensionInstalled = true,
                extensionPackage = "top.linkora.extension.pccontrol",
                extensionVersion = "0.1.0",
                extensionTrusted = true,
                protocolVersion = 1,
                listenerState = "listening",
                lanAddress = "192.168.1.50",
                lanPort = 47824,
                sessionExpiresAtEpochMs = 2_000L,
                pairedClients = emptyList(),
                currentClientId = null,
            ),
            settings = PcControlPhoneSettings(
                appMode = "linkora_managed",
                hostingAccess = "device_only",
                bindHost = "127.0.0.1",
                localPort = 8787,
                activeProjectKind = "node",
                launchCommand = "node server.js",
                appVersion = "0.7.0",
                protocolVersion = 1,
                sessionDurationMinutes = 30,
                extensionInstalled = true,
            ),
        )
        assertTrue(PcControlEndpoints.render(PcControlPaths.OVERVIEW, emptyMap(), richSnapshot).contains("Pixel 8"))
        assertTrue(PcControlEndpoints.render(PcControlPaths.PROCESSES, emptyMap(), richSnapshot).contains("linkora-app"))
        assertTrue(PcControlEndpoints.render(PcControlPaths.STORAGE, emptyMap(), richSnapshot).contains("volumeTotalBytes"))
        assertTrue(PcControlEndpoints.render(PcControlPaths.NETWORK, emptyMap(), richSnapshot).contains("wlan0"))
        assertTrue(PcControlEndpoints.render(PcControlPaths.EVENTS, emptyMap(), richSnapshot).contains("pairing_succeeded"))
        assertTrue(PcControlEndpoints.render(PcControlPaths.DEVICES, emptyMap(), richSnapshot, currentClientId = "pc-99").contains("\"currentClientId\":\"pc-99\""))
        assertTrue(PcControlEndpoints.render(PcControlPaths.SETTINGS, emptyMap(), richSnapshot).contains("\"localPort\":8787"))
        val panelSnapshot = PcControlEndpoints.renderPanelSnapshot(richSnapshot)
        assertTrue(panelSnapshot.contains("\"overview\":{"))
        assertTrue(panelSnapshot.contains("\"projects\":{"))
        assertTrue(panelSnapshot.contains("\"settings\":{"))

        val filteredLogs = PcControlEndpoints.render(PcControlPaths.LOGS, mapOf("source" to "database", "limit" to "5"), richSnapshot)
        assertTrue(filteredLogs.contains("mariadb listening"))
        assertFalse(filteredLogs.contains("node booted"))
    }
}
