package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList

class PcControlManagementTest {
    private val random = SecureRandom()

    private class FakeServices : PcControlTransportServices {
        var enabled = true
        var expiresAt = Long.MAX_VALUE
        var now = 1_000_000L
        val secrets = HashMap<String, ByteArray>()
        val audit = CopyOnWriteArrayList<PcControlAuditEvent>()
        val commands = CopyOnWriteArrayList<String>()
        var outcome = PcControlManagementOutcome(true, "node", "Start requested.")
        var attempts = 0

        override fun sessionBinding(nowMs: Long) =
            PcControlRequestAuth.SessionBinding("session-1", enabled, expiresAt)

        override fun activePairingCode(nowMs: Long): String? = "ABCD1234"

        override fun notePairingAttempt(succeeded: Boolean, nowMs: Long): Boolean {
            attempts += 1
            return attempts <= PcControlTransport.MAX_PAIRING_ATTEMPTS
        }

        override fun clientSecret(clientId: String): ByteArray? = secrets[clientId]

        override fun savePairedClient(
            clientId: String,
            clientName: String,
            secret: ByteArray,
            nowMs: Long,
        ): Boolean {
            secrets[clientId] = secret
            return true
        }

        override fun snapshot(nowMs: Long) = PcControlSnapshot(
            generatedAtEpochMs = nowMs,
            projects = PcControlProjects(active = "node", items = emptyList()),
            runtimes = emptyList(),
            logs = PcControlLogTail(emptyList(), total = 0, truncated = false),
            database = PcControlDatabase("mariadb", "Stopped", false, null, "not started"),
        )

        override fun manage(commandId: String, nowMs: Long): PcControlManagementOutcome {
            commands += commandId
            return outcome
        }

        override fun audit(event: PcControlAuditEvent) {
            audit += event
        }

        override fun nowMs(): Long = now
    }

    private class PairedClient(val clientId: String, val name: String, val keyPair: KeyPair, val secret: ByteArray)

    private fun request(
        method: String,
        path: String,
        envelope: String = "",
        body: String = "",
    ) = PcControlHttpRequest(
        method = method,
        path = path,
        query = emptyMap(),
        headers = if (envelope.isEmpty()) emptyMap() else mapOf(
            PcControlTransportEngine.HEADER_REQUEST to envelope,
        ),
        body = body,
        remoteAddress = "192.168.1.30",
    )

    private fun pair(engine: PcControlTransportEngine, services: FakeServices): PairedClient {
        val clientId = PcControlCrypto.randomToken(random, 16)
        val keyPair = PcControlCrypto.newKeyPair(random)
        val clientPublic = PcControlCrypto.encodePublicKey(keyPair.public)
        val nonce = PcControlCrypto.randomToken(random, 16)
        val pairEnvelope = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).encode(
            mapOf(
                "kind" to "pair",
                "clientId" to clientId,
                "clientName" to "dev-laptop",
                "clientPublic" to clientPublic,
                "ts" to services.now.toString(),
                "nonce" to nonce,
                "proof" to PcControlPairing.requestProof(
                    PcControlPairing.pairingKey("ABCD1234"),
                    clientId,
                    "dev-laptop",
                    clientPublic,
                    services.now,
                    nonce,
                ),
            ),
        )
        val response = engine.handle(
            request("POST", PcControlTransportEngine.PAIRING_PATH, body = pairEnvelope),
        )
        assertEquals(200, response.status)
        val ack = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
            .decode(String(response.body, Charsets.UTF_8))
        val serverPublic = ack.requireString("serverPublic")
        val secret = PcControlPairing.deriveDeviceSecret(
            PcControlCrypto.agree(keyPair.private, PcControlCrypto.decodePublicKey(serverPublic)),
            clientId,
            ack.requireString("serverId"),
        )
        return PairedClient(clientId, "dev-laptop", keyPair, secret)
    }

    private fun signed(
        client: PairedClient,
        path: String,
        method: String = "POST",
        timestampMs: Long = 1_000_000L,
        nonce: String = PcControlCrypto.randomToken(random, 16),
        sessionId: String = "session-1",
    ): String = PcControlEnvelopes.encodeRequestHeader(
        PcControlTransportRequest(
            clientId = client.clientId,
            sessionId = sessionId,
            method = method,
            path = path,
            query = emptyMap(),
            timestampMs = timestampMs,
            nonce = nonce,
            proof = PcControlRequestAuth.proof(
                client.secret, client.clientId, sessionId, method, path, timestampMs, nonce,
            ),
        ),
    )

    private fun open(
        response: PcControlHttpResponse,
        client: PairedClient,
        command: PcControlManagement.Command,
        nonce: String,
    ): String {
        val ack = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
            .decode(String(response.body, Charsets.UTF_8))
        val sealed = ack.requireString("cipher")
        val proof = ack.requireString("serverProof")
        val status = ack.requireString("status").toInt()
        val plaintext = PcControlEnvelopes.openResponse(
            client.secret,
            PcControlTransportRequest(
                client.clientId, "session-1", "POST", command.path, emptyMap(), 1_000_000L, nonce, "",
            ),
            status,
            sealed,
            proof,
        )
        return plaintext
    }

    @Test
    fun `the allow-list is exactly the fixed command set`() {
        assertEquals(5, PcControlManagement.COMMANDS.size)
        assertEquals(
            PcControlPaths.MANAGEMENT,
            PcControlManagement.COMMANDS.map { it.path }.toSet(),
        )
        PcControlManagement.COMMANDS.forEach { command ->
            assertEquals(command, PcControlManagement.forPath(command.path))
            assertEquals(command, PcControlManagement.forId(command.id))
        }
        assertEquals(null, PcControlManagement.forPath("/v1/server/delete"))
        assertEquals(null, PcControlManagement.forId("shell.run"))
    }

    @Test
    fun `management only accepts post`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val response = engine.handle(
            request("GET", PcControlPaths.SERVER_START, signed(client, PcControlPaths.SERVER_START, method = "GET")),
        )
        assertEquals(405, response.status)
        assertTrue(services.commands.isEmpty())
    }

    @Test
    fun `unauthenticated management never runs a command`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        pair(engine, services)
        val response = engine.handle(request("POST", PcControlPaths.SERVER_START))
        assertEquals(401, response.status)
        assertTrue(services.commands.isEmpty())
    }

    @Test
    fun `an unknown management path is not found`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val response = engine.handle(
            request("POST", "/v1/server/delete", signed(client, "/v1/server/delete")),
        )
        assertEquals(404, response.status)
        assertTrue(services.commands.isEmpty())
    }

    @Test
    fun `accepted management reaches the app and is sealed`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val command = PcControlManagement.forPath(PcControlPaths.SERVER_START)!!
        val nonce = PcControlCrypto.randomToken(random, 16)
        val response = engine.handle(
            request(
                "POST",
                command.path,
                signed(client, command.path, nonce = nonce),
            ),
        )
        assertEquals(200, response.status)
        assertEquals(listOf("server.start"), services.commands.toList())
        val body = open(response, client, command, nonce)
        assertTrue(body.contains("\"action\":\"server.start\""))
        assertTrue(body.contains("\"accepted\":true"))
        assertTrue(body.contains("\"runtime\":\"node\""))
        assertTrue(
            services.audit.any {
                it.type == PcControlAuditTypes.COMMAND && it.outcome == PcControlAuditOutcomes.OK
            },
        )
    }

    @Test
    fun `refused management is sealed with a conflict and a readable reason`() {
        val services = FakeServices()
        services.outcome = PcControlManagementOutcome.unavailable(
            "Android blocked starting the server while Linkora was in the background.",
        )
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val command = PcControlManagement.forPath(PcControlPaths.SERVER_RESTART)!!
        val nonce = PcControlCrypto.randomToken(random, 16)
        val response = engine.handle(
            request("POST", command.path, signed(client, command.path, nonce = nonce)),
        )
        assertEquals(409, response.status)
        val body = open(response, client, command, nonce)
        assertTrue(body.contains("\"accepted\":false"))
        assertTrue(body.contains("background"))
        assertTrue(
            services.audit.any {
                it.type == PcControlAuditTypes.COMMAND && it.outcome == PcControlAuditOutcomes.ERROR
            },
        )
    }

    @Test
    fun `a replayed management request does not run twice`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val command = PcControlManagement.forPath(PcControlPaths.SERVER_STOP)!!
        val envelope = signed(client, command.path)
        engine.handle(request("POST", command.path, envelope))
        val replay = engine.handle(request("POST", command.path, envelope))
        assertEquals(409, replay.status)
        assertEquals(1, services.commands.size)
    }

    @Test
    fun `a disabled session refuses management`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        services.enabled = false
        val command = PcControlManagement.forPath(PcControlPaths.DATABASE_START)!!
        val response = engine.handle(
            request("POST", command.path, signed(client, command.path)),
        )
        assertEquals(403, response.status)
        assertTrue(services.commands.isEmpty())
    }

    @Test
    fun `the status reply advertises the management capability`() {
        val services = FakeServices()
        val engine = PcControlTransportEngine(services, PcControlReplayGuard())
        val client = pair(engine, services)
        val nonce = PcControlCrypto.randomToken(random, 16)
        val response = engine.handle(
            request("GET", PcControlPaths.STATUS, signed(client, PcControlPaths.STATUS, method = "GET", nonce = nonce)),
        )
        assertEquals(200, response.status)
        val ack = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)
            .decode(String(response.body, Charsets.UTF_8))
        val plaintext = PcControlEnvelopes.openResponse(
            client.secret,
            PcControlTransportRequest(
                client.clientId, "session-1", "GET", PcControlPaths.STATUS, emptyMap(), 1_000_000L, nonce, "",
            ),
            200,
            ack.requireString("cipher"),
            ack.requireString("serverProof"),
        )
        assertTrue(plaintext.contains(PcControlTransportCapability.MANAGE_SERVERS))
        assertNotNull(plaintext)
        assertFalse(plaintext.contains("server.start"))
    }
}
