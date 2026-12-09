package top.linkora.extension.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.transport.PcControlEnvelopeCodec
import top.linkora.pccontrol.contract.transport.PcControlHttpRequest
import top.linkora.pccontrol.contract.transport.PcControlRelay
import top.linkora.pccontrol.contract.transport.PcControlTransport
import top.linkora.pccontrol.contract.transport.PcControlTransportErrors
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class PcControlLanListenerTest {
    private val codec = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)

    private fun errorBody(code: String): String =
        codec.encode(mapOf("kind" to "error", "error" to code))

    @Test
    fun sessionEndingRepliesCloseTheListener() {
        assertTrue(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.DISABLED)))
        assertTrue(
            PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.EXPIRED_SESSION)),
        )
    }

    @Test
    fun denialForOneClientKeepsTheSocketUp() {
        // An unpaired LAN peer must not be able to shut the listener down.
        assertFalse(
            PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.UNAUTHORIZED)),
        )
        assertFalse(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.MALFORMED)))
        assertFalse(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.REPLAY)))
        assertFalse(PcControlLanListener.isTerminalReply(""))
        assertFalse(PcControlLanListener.isTerminalReply("not an envelope"))
    }

    @Test
    fun browserRoutesMapOnlyToFixedPhoneEndpoints() {
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.OVERVIEW,
            PcControlLanListener.panelRoute("/api/overview"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.SERVER_RESTART,
            PcControlLanListener.panelRoute("/api/server/restart"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PROJECT_ACTIVATE,
            PcControlLanListener.panelRoute("/api/projects/activate"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PROJECT_RENAME,
            PcControlLanListener.panelRoute("/api/projects/rename"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_ACCOUNT,
            PcControlLanListener.panelRoute("/api/account"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PUBLISH_CLAIM,
            PcControlLanListener.panelRoute("/api/publish/claim"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_TABLES,
            PcControlLanListener.panelRoute("/api/database/tables"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_TABLE,
            PcControlLanListener.panelRoute("/api/database/table"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_IMPORT,
            PcControlLanListener.panelRoute("/api/database/import"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_BACKUPS,
            PcControlLanListener.panelRoute("/api/sqlite/backups"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_V2_RUNTIME_ACTION,
            PcControlLanListener.panelRoute("/api/v2/runtime/action"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SNAPSHOT,
            PcControlLanListener.panelRoute("/api/snapshot"),
        )
        assertEquals(null, PcControlLanListener.panelRoute("/api/shell"))
        assertEquals(null, PcControlLanListener.panelRoute("/v1/overview"))
    }

    @Test
    fun v2RuntimeActionRouteRequiresPostAndPanelHeader() {
        val getResp = listener().handle(request("GET", "/api/v2/runtime/action"))
        assertEquals(405, getResp.status)
        val noHeader = listener().handle(request("POST", "/api/v2/runtime/action", body = "{}"))
        assertEquals(403, noHeader.status)
        val ok = listener().handle(
            request(
                method = "POST",
                path = "/api/v2/runtime/action",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"packageName\":\"top.linkora.runtime.postgresql\",\"action\":\"status\"}",
            ),
        )
        assertEquals(200, ok.status)
    }

    @Test
    fun sqliteBackupsRouteRequiresPostAndPanelHeader() {
        val getResp = listener().handle(request("GET", "/api/sqlite/backups"))
        assertEquals(405, getResp.status)
        val noHeader = listener().handle(request("POST", "/api/sqlite/backups", body = "{}"))
        assertEquals(403, noHeader.status)
        val ok = listener().handle(
            request(
                method = "POST",
                path = "/api/sqlite/backups",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"kind\":\"static\",\"action\":\"list\"}",
            ),
        )
        assertEquals(200, ok.status)
    }

    @Test
    fun authRoutesMapCorrectlyAndForwardTlsFingerprintAndBearerTokenOverBinderRelay() {
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_AUTH_STATUS,
            PcControlLanListener.panelRoute("/api/auth/status"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_AUTH_PAIR,
            PcControlLanListener.panelRoute("/api/auth/pair"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_AUTH_LOGOUT,
            PcControlLanListener.panelRoute("/api/auth/logout"),
        )
        assertEquals(403, listener().handle(request("POST", "/api/auth/pair", body = "{}")).status)
        assertEquals(403, listener().handle(request("POST", "/api/auth/logout", body = "{}")).status)
        assertEquals(405, listener().handle(request("GET", "/api/auth/pair")).status)

        var relayedEnvelope = ""
        val link = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("unused")
            override fun panel(request: String): String {
                relayedEnvelope = PcControlRelay.decodeRequest(request).envelope
                return PcControlRelay.encodeResponse(200, "{}")
            }
            override fun transportState(state: String) = ""
        }
        val token = "lkp_testtoken0123456789abcdefghijklmnopqrstuvwxyz"
        val res = PcControlLanListener(
            link = { link },
            initialTlsFingerprint = TEST_TLS_FINGERPRINT,
        ).handle(
            request(
                method = "POST",
                path = "/api/sqlite/query",
                headers = mapOf(
                    "x-linkora-panel" to "1",
                    "authorization" to "Bearer $token",
                ),
                body = "{}",
            ),
        )
        assertEquals(200, res.status)
        val relayAuth = top.linkora.pccontrol.contract.transport.PanelAuthHeader.decodeRelayAuth(relayedEnvelope)
        assertEquals(TEST_TLS_FINGERPRINT, relayAuth.tlsFingerprint)
        assertEquals(token, relayAuth.sessionToken)
    }

    @Test
    fun listenerFailsClosedWithoutTlsIdentityAndNeverFallsBackToHttp() {
        val link = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("unused")
            override fun panel(request: String) = error("must not relay without TLS")
            override fun transportState(state: String) = ""
        }
        val uninitialized = PcControlLanListener(
            link = { link },
            tlsProvider = { null },
        )
        val response = uninitialized.handle(request("GET", "/api/auth/status"))
        assertEquals(503, response.status)
        assertTrue(String(response.body).contains("panel_tls_required"))

        val startResult = uninitialized.start()
        assertTrue(
            "Listener must fail closed when TLS material is unavailable",
            startResult is PcControlLanListener.StartResult.Failed,
        )
        assertFalse(uninitialized.isListening)
    }

    @Test
    fun liveHttpsListenerEnforcesTlsIdentityPairingPlainHttpRejectionAndRotationRevocation() {
        val lanSelection = top.linkora.pccontrol.contract.transport.PcControlLanAddress.select()
        org.junit.Assume.assumeTrue(
            "Host has no RFC1918 LAN interface",
            lanSelection is top.linkora.pccontrol.contract.transport.PcControlLanAddress.Selection.Available,
        )

        val lock = Any()
        var window: top.linkora.pccontrol.contract.transport.PanelPairingWindowState? =
            top.linkora.pccontrol.contract.transport.PanelPairingWindowState(
                code = "PAWR2345",
                expiresAtEpochMs = 9_999_999_999_999L,
                attempts = 0,
            )
        val sessions = mutableMapOf<String, top.linkora.pccontrol.contract.transport.PcControlPanelSession>()
        val brokerCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val brokerLink = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("unused")
            override fun transportState(state: String) = ""
            override fun panel(request: String): String {
                brokerCalls.incrementAndGet()
                val req = PcControlRelay.decodeRequest(request)
                val auth = top.linkora.pccontrol.contract.transport.PanelAuthHeader.decodeRelayAuth(req.envelope)
                val tlsFp = auth.tlsFingerprint
                    ?: return PcControlRelay.encodeResponse(403, "{\"error\":\"panel_tls_required\"}")
                if (req.path == top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_AUTH_PAIR) {
                    val submittedCode = Regex("\"code\":\"([^\"]+)\"").find(req.body)?.groupValues?.get(1).orEmpty()
                    val outcome = synchronized(lock) {
                        val tx = object : top.linkora.pccontrol.contract.transport.PanelPairingTransaction {
                            override fun readWindow() = window
                            override fun writeAttempts(attempts: Int) {
                                window = window?.copy(attempts = attempts)
                            }
                            override fun ensureTransportId() = "gen-live"
                            override fun commitPairedSessionAndConsumeWindow(
                                session: top.linkora.pccontrol.contract.transport.PcControlPanelSession,
                            ): Boolean {
                                sessions[session.tokenHash] = session
                                window = null
                                return true
                            }
                        }
                        top.linkora.pccontrol.contract.transport.PcControlPanelSessionAuthenticator.redeemAtomically(
                            rawCode = submittedCode,
                            rawClientName = "Live HTTPS Client",
                            tlsFingerprint = tlsFp,
                            nowMs = 10_000L,
                            transaction = tx,
                        )
                    }
                    return when (outcome) {
                        is top.linkora.pccontrol.contract.transport.PanelPairOutcome.Paired ->
                            PcControlRelay.encodeResponse(
                                200,
                                "{\"authenticated\":true,\"sessionToken\":\"${outcome.sessionToken}\"}",
                            )
                        is top.linkora.pccontrol.contract.transport.PanelPairOutcome.Rejected ->
                            PcControlRelay.encodeResponse(
                                outcome.status,
                                "{\"error\":\"${outcome.errorCode}\"}",
                            )
                    }
                }
                val validation = top.linkora.pccontrol.contract.transport.PcControlPanelSessionAuthenticator.authenticate(
                    rawToken = auth.sessionToken,
                    currentTransportId = "gen-live",
                    currentTlsFingerprint = tlsFp,
                    lookupByHash = { sessions[it] },
                    nowMs = 20_000L,
                )
                if (validation !is top.linkora.pccontrol.contract.transport.PanelSessionValidation.Valid) {
                    return PcControlRelay.encodeResponse(401, "{\"error\":\"${validation.errorCode}\"}")
                }
                return PcControlRelay.encodeResponse(200, "{\"rows\":[[\"ok\"]]}")
            }
        }

        fun sendHttps(
            address: String,
            port: Int,
            pinnedFp: String,
            rawHttp: String,
        ): String {
            val ctx = top.linkora.pccontrol.contract.transport.PcControlTls.pinnedClientSslContext(pinnedFp)
            return (ctx.socketFactory.createSocket(address, port) as javax.net.ssl.SSLSocket).use { socket ->
                socket.soTimeout = 5_000
                socket.startHandshake()
                socket.getOutputStream().write(rawHttp.toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
                socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            }
        }

        val listener1 = PcControlLanListener(
            link = { brokerLink },
            port = 0,
            tlsProvider = { addr -> top.linkora.pccontrol.contract.transport.PcControlTls.generate(addr) },
        )
        val started1 = listener1.start() as PcControlLanListener.StartResult.Started
        val token: String
        try {
            // 1. Plain HTTP to live listener fails at TLS handshake and never reaches broker
            val callsBeforePlain = brokerCalls.get()
            java.net.Socket(started1.address, started1.port).use { plain ->
                plain.soTimeout = 3_000
                val payload = "{\"code\":\"PAWR-2345\"}"
                plain.getOutputStream().write(
                    (
                        "POST /api/auth/pair HTTP/1.1\r\n" +
                            "Host: ${started1.address}:${started1.port}\r\n" +
                            "X-Linkora-Panel: 1\r\n" +
                            "Content-Length: ${payload.length}\r\n\r\n$payload"
                        ).toByteArray(Charsets.US_ASCII),
                )
                plain.getOutputStream().flush()
                val reply = runCatching { plain.getInputStream().readBytes().toString(Charsets.UTF_8) }
                    .getOrDefault("")
                assertFalse("Plain HTTP must not return HTTP response", reply.startsWith("HTTP/"))
            }
            assertEquals("Plain HTTP must never invoke broker", callsBeforePlain, brokerCalls.get())

            // 2. Unauthenticated HTTPS database query -> 401 panel_auth_required
            val unauthResp = sendHttps(
                started1.address,
                started1.port,
                started1.tlsFingerprint,
                "POST /api/sqlite/query HTTP/1.1\r\n" +
                    "Host: ${started1.address}:${started1.port}\r\n" +
                    "X-Linkora-Panel: 1\r\n" +
                    "Content-Length: 2\r\n" +
                    "Connection: close\r\n\r\n{}",
            )
            assertTrue(unauthResp.startsWith("HTTP/1.1 401"))
            assertTrue(unauthResp.contains("panel_auth_required"))

            // 3. Pair over verified pinned HTTPS -> 200 + sessionToken
            val pairPayload = "{\"code\":\"PAWR-2345\",\"clientName\":\"Live HTTPS Client\"}"
            val pairResp = sendHttps(
                started1.address,
                started1.port,
                started1.tlsFingerprint,
                "POST /api/auth/pair HTTP/1.1\r\n" +
                    "Host: ${started1.address}:${started1.port}\r\n" +
                    "X-Linkora-Panel: 1\r\n" +
                    "Content-Length: ${pairPayload.length}\r\n" +
                    "Connection: close\r\n\r\n$pairPayload",
            )
            assertTrue("Expected 200 on pinned HTTPS pair, got: $pairResp", pairResp.startsWith("HTTP/1.1 200"))
            assertTrue(pairResp.contains("Strict-Transport-Security:"))
            token = Regex("\"sessionToken\":\"([^\"]+)\"").find(pairResp)!!.groupValues[1]

            // 4. Authenticated HTTPS SQLite query succeeds
            val okResp = sendHttps(
                started1.address,
                started1.port,
                started1.tlsFingerprint,
                "POST /api/sqlite/query HTTP/1.1\r\n" +
                    "Host: ${started1.address}:${started1.port}\r\n" +
                    "X-Linkora-Panel: 1\r\n" +
                    "Authorization: Bearer $token\r\n" +
                    "Content-Length: 2\r\n" +
                    "Connection: close\r\n\r\n{}",
            )
            assertTrue(okResp.startsWith("HTTP/1.1 200"))
            assertTrue(okResp.contains("\"rows\""))
        } finally {
            listener1.stop()
        }

        // 5. Rotate TLS certificate -> old session token is immediately revoked under new TLS identity
        val listener2 = PcControlLanListener(
            link = { brokerLink },
            port = 0,
            tlsProvider = { addr -> top.linkora.pccontrol.contract.transport.PcControlTls.generate(addr) },
        )
        val started2 = listener2.start() as PcControlLanListener.StartResult.Started
        try {
            assertTrue(started1.tlsFingerprint != started2.tlsFingerprint)
            val afterRotateResp = sendHttps(
                started2.address,
                started2.port,
                started2.tlsFingerprint,
                "POST /api/sqlite/query HTTP/1.1\r\n" +
                    "Host: ${started2.address}:${started2.port}\r\n" +
                    "X-Linkora-Panel: 1\r\n" +
                    "Authorization: Bearer $token\r\n" +
                    "Content-Length: 2\r\n" +
                    "Connection: close\r\n\r\n{}",
            )
            assertTrue(afterRotateResp.startsWith("HTTP/1.1 401"))
            assertTrue(afterRotateResp.contains("panel_session_revoked"))
        } finally {
            listener2.stop()
        }
    }

    @Test
    fun liveListenerSupportsExplicitHttpAndRestartsBetweenHttpsAndHttpWithoutFallback() {
        val lanSelection = top.linkora.pccontrol.contract.transport.PcControlLanAddress.select()
        org.junit.Assume.assumeTrue(
            "Host has no RFC1918 LAN interface",
            lanSelection is top.linkora.pccontrol.contract.transport.PcControlLanAddress.Selection.Available,
        )

        var lastDecodedAuth: top.linkora.pccontrol.contract.transport.PanelRelayAuth? = null
        val link = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("unused")
            override fun transportState(state: String) = ""
            override fun panel(request: String): String {
                val req = PcControlRelay.decodeRequest(request)
                lastDecodedAuth = top.linkora.pccontrol.contract.transport.PanelAuthHeader.decodeRelayAuth(req.envelope)
                return PcControlRelay.encodeResponse(200, "{\"scheme\":\"${lastDecodedAuth?.transportScheme}\"}")
            }
        }

        // 1. HTTPS enabled with missing TLS provider MUST fail closed (no HTTP fallback!)
        val brokenHttps = PcControlLanListener(
            link = { link },
            port = 0,
            useHttps = true,
            tlsProvider = { null },
        )
        assertTrue(brokenHttps.start() is PcControlLanListener.StartResult.Failed)
        assertFalse(brokenHttps.isListening)

        // 2. Explicit HTTP mode (useHttps = false) binds plain HTTP on private LAN IP with empty TLS fingerprint
        val httpListener = PcControlLanListener(
            link = { link },
            port = 0,
            useHttps = false,
            tlsProvider = { error("TLS must not be initialized when HTTPS is explicitly disabled") },
        )
        val startedHttp = httpListener.start() as PcControlLanListener.StartResult.Started
        try {
            assertEquals("http", startedHttp.transportScheme)
            assertEquals("", startedHttp.tlsFingerprint)
            assertEquals("", httpListener.boundTlsFingerprint)
            assertEquals("http", httpListener.boundTransportScheme)

            java.net.Socket(startedHttp.address, startedHttp.port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(
                    (
                        "GET /api/auth/status HTTP/1.1\r\n" +
                            "Host: ${startedHttp.address}:${startedHttp.port}\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII),
                )
                socket.getOutputStream().flush()
                val resp = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue("Expected HTTP 200 in explicit HTTP mode, got: $resp", resp.startsWith("HTTP/1.1 200"))
                assertFalse("Plain HTTP must not emit HSTS", resp.contains("Strict-Transport-Security:"))
                assertTrue(resp.contains("\"scheme\":\"http\""))
            }
            assertEquals("http", lastDecodedAuth?.transportScheme)
            assertEquals(null, lastDecodedAuth?.tlsFingerprint)
        } finally {
            httpListener.stop()
        }

        // 3. Restarting back in HTTPS mode immediately rejects plain HTTP again
        val httpsListener = PcControlLanListener(
            link = { link },
            port = 0,
            useHttps = true,
            tlsProvider = { addr -> top.linkora.pccontrol.contract.transport.PcControlTls.generate(addr) },
        )
        val startedHttps = httpsListener.start() as PcControlLanListener.StartResult.Started
        try {
            assertEquals("https", startedHttps.transportScheme)
            assertTrue(top.linkora.pccontrol.contract.transport.PcControlTls.isValidFingerprint(startedHttps.tlsFingerprint))
            java.net.Socket(startedHttps.address, startedHttps.port).use { plain ->
                plain.soTimeout = 3_000
                plain.getOutputStream().write(
                    "GET /api/auth/status HTTP/1.1\r\nHost: ${startedHttps.address}\r\n\r\n".toByteArray(Charsets.US_ASCII),
                )
                plain.getOutputStream().flush()
                val reply = runCatching { plain.getInputStream().readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
                assertFalse("Plain HTTP must be rejected once HTTPS is re-enabled", reply.startsWith("HTTP/"))
            }
        } finally {
            httpsListener.stop()
        }
    }

    @Test
    fun dashboardAssetsAreServedByTheAndroidListener() {
        val listener = listener(asset = "<title>Linkora Server Management</title>")
        val response = listener.handle(request("GET", "/"))

        assertEquals(200, response.status)
        assertEquals("text/html; charset=utf-8", response.contentType)
        assertTrue(String(response.body).contains("Linkora Server Management"))
    }

    @Test
    fun dashboardApiUsesTheTrustedPanelBinderMethod() {
        var relayedPath = ""
        val link = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("legacy transport must not be used")
            override fun panel(request: String): String {
                relayedPath = PcControlRelay.decodeRequest(request).path
                return PcControlRelay.encodeResponse(200, "{\"hostRole\":\"android-phone\"}")
            }
            override fun transportState(state: String) = ""
        }
        val response = PcControlLanListener(
            link = { link },
            initialTlsFingerprint = TEST_TLS_FINGERPRINT,
        ).handle(request("GET", "/api/overview"))

        assertEquals(top.linkora.pccontrol.contract.transport.PcControlPaths.OVERVIEW, relayedPath)
        assertEquals(200, response.status)
        assertEquals("application/json; charset=utf-8", response.contentType)
        assertTrue(String(response.body).contains("android-phone"))
    }

    @Test
    fun managementPostRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/server/start"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun databaseTablePreviewRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/database/table"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun databaseImportRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/database/import"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun sourceUploadIsForwardedAsAPostToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/projects/file",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun projectActivationIsForwardedAsAPostToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/projects/activate",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"kind\":\"node\"}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun publishRequestRequiresThePanelHeader() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/publish/claim",
                body = "{\"label\":\"demo\",\"poolId\":\"pool\"}",
            ),
        )
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun publishRequestIsForwardedToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/publish/claim",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"label\":\"demo\",\"poolId\":\"pool\"}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun sqlitePanelRoutesRequirePostAndPanelOriginHeader() {
        val routes = listOf(
            "/api/sqlite/databases" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_DATABASES,
            "/api/sqlite/create" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_CREATE,
            "/api/sqlite/tables" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_TABLES,
            "/api/sqlite/table" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_TABLE,
            "/api/sqlite/query" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_QUERY,
            "/api/sqlite/import" to top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_IMPORT,
        )
        val lanListener = listener()
        for ((route, contractPath) in routes) {
            assertEquals(contractPath, PcControlLanListener.panelRoute(route))

            val getResponse = lanListener.handle(request("GET", route))
            assertEquals("GET must be rejected for $route", 405, getResponse.status)

            val missingHeader = lanListener.handle(request("POST", route, body = "{}"))
            assertEquals("Missing panel header must be rejected for $route", 403, missingHeader.status)
            assertTrue(String(missingHeader.body).contains("panel_origin"))

            val authorized = lanListener.handle(
                request(
                    method = "POST",
                    path = route,
                    headers = mapOf("x-linkora-panel" to "1"),
                    body = "{}",
                ),
            )
            assertEquals("Authorized POST must forward for $route", 200, authorized.status)
        }
    }

    @Test
    fun discoveryAnswersAProbeOnTheWildcardSocket() {
        val responder = PcControlDiscoveryResponder(
            port = 47824,
            deviceLabel = "Pixel QA",
            bindPort = 0,
        )
        responder.start()
        try {
            assertTrue(responder.boundPort > 0)
            DatagramSocket().use { probe ->
                probe.soTimeout = 3000
                val request = PcControlTransport.DISCOVERY_REQUEST.toByteArray(Charsets.UTF_8)
                probe.send(
                    DatagramPacket(
                        request,
                        request.size,
                        InetAddress.getLoopbackAddress(),
                        responder.boundPort,
                    ),
                )
                val buffer = ByteArray(128)
                val reply = DatagramPacket(buffer, buffer.size)
                probe.receive(reply)
                val text = String(reply.data, 0, reply.length, Charsets.UTF_8)
                assertTrue(text.startsWith("${PcControlTransport.DISCOVERY_RESPONSE} 47824 "))
                assertTrue(text.endsWith("Pixel QA"))
            }
        } finally {
            responder.stop()
        }
    }

    @Test
    fun discoveryIgnoresAPacketThatIsNotTheProbe() {
        val responder = PcControlDiscoveryResponder(
            port = 47824,
            deviceLabel = "Pixel QA",
            bindPort = 0,
        )
        responder.start()
        try {
            DatagramSocket().use { probe ->
                probe.soTimeout = 600
                val junk = "hello".toByteArray(Charsets.UTF_8)
                probe.send(
                    DatagramPacket(
                        junk,
                        junk.size,
                        InetAddress.getLoopbackAddress(),
                        responder.boundPort,
                    ),
                )
                val buffer = ByteArray(128)
                val reply = DatagramPacket(buffer, buffer.size)
                var answered = true
                try {
                    probe.receive(reply)
                } catch (_: SocketTimeoutException) {
                    answered = false
                }
                assertFalse("a stray datagram must not be answered", answered)
            }
        } finally {
            responder.stop()
        }
    }

    @Test
    fun aStopAfterListeningIsStillReportedToTheApp() {
        // Expiry, deactivation and ACTION_STOP close the socket themselves, so the
        // app would keep showing "listening" unless the stop is reported.
        assertTrue(shouldReportStop(PcControlLanState.LISTENING))
        assertTrue(shouldReportStop(null))
    }

    @Test
    fun anAlreadyStoppedOrDefaultedListenerIsNotReportedTwice() {
        assertFalse(shouldReportStop(PcControlLanState.STOPPED))
        assertFalse("a failure the operator must still see is not overwritten", shouldReportStop(PcControlLanState.ERROR))
    }

    @Test
    fun aRestartWithoutAnExplicitStartNeverListens() {
        // Device finding 2026-12-03: after revoking the PC the listener came
        // back, so a restart or redelivered intent must not count as activation.
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide(null, activated = false, ACTION_START, ACTION_STOP),
        )
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide("", activated = false, ACTION_START, ACTION_STOP),
        )
        assertEquals(
            PcControlLanResume.RESUME,
            PcControlLanResume.decide(null, activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anExplicitStopBeatsEveryResumeRequest() {
        for (activated in listOf(true, false)) {
            assertEquals(
                PcControlLanResume.STOP,
                PcControlLanResume.decide(ACTION_STOP, activated, ACTION_START, ACTION_STOP),
            )
        }
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide(ACTION_STOP, activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anExplicitStartFromTheTrustedAppStillActivates() {
        assertEquals(
            PcControlLanResume.RESUME,
            PcControlLanResume.decide(ACTION_START, activated = false, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anUnknownStartActionNeverListens() {
        assertEquals(
            PcControlLanResume.IGNORE,
            PcControlLanResume.decide("com.example.OTHER", activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun brokerReconnectBackoffStartsFastAndStopsGrowing() {
        assertEquals(1_000L, PcControlReconnectPolicy.delayMs(0))
        assertEquals(2_000L, PcControlReconnectPolicy.delayMs(1))
        assertEquals(16_000L, PcControlReconnectPolicy.delayMs(4))
        assertEquals(30_000L, PcControlReconnectPolicy.delayMs(5))
        assertEquals(30_000L, PcControlReconnectPolicy.delayMs(50))
    }

    private companion object {
        const val ACTION_START = PcControlLanService.ACTION_START
        const val ACTION_STOP = PcControlLanService.ACTION_STOP
        val TEST_TLS_FINGERPRINT = "a".repeat(64)

        fun request(
            method: String,
            path: String,
            headers: Map<String, String> = emptyMap(),
            body: String = "",
        ) = PcControlHttpRequest(
            method = method,
            path = path,
            query = emptyMap(),
            headers = headers,
            body = body,
            remoteAddress = "192.168.1.10",
        )

        fun listener(asset: String? = null): PcControlLanListener {
            val link = object : PcControlBrokerLink {
                override fun isAlive() = true
                override fun transport(request: String) = ""
                override fun panel(request: String) = PcControlRelay.encodeResponse(200, "{}")
                override fun transportState(state: String) = ""
            }
            return PcControlLanListener(
                link = { link },
                assetLoader = { asset?.toByteArray() },
                initialTlsFingerprint = TEST_TLS_FINGERPRINT,
            )
        }
    }
}
