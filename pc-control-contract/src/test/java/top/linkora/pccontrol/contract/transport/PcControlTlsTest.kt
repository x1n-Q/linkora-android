package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

class PcControlTlsTest {
    @Test
    fun generatesValidEcdsaP256X509CertificateWithIpSanAndPkcs12RoundTrip() {
        val ip = InetAddress.getByName("192.168.100.70") as Inet4Address
        val nowMs = 1_750_000_000_000L
        val material = PcControlTls.generate(ipAddress = ip, nowMs = nowMs)

        assertTrue(PcControlTls.isValidFingerprint(material.sha256FingerprintHex))
        assertEquals(64, material.sha256FingerprintHex.length)
        assertEquals(95, material.formattedFingerprint.length) // 32 hex pairs + 31 colons
        assertEquals(
            material.sha256FingerprintHex,
            PcControlTls.sha256Fingerprint(material.certificate),
        )
        assertEquals("EC", material.privateKey.algorithm)
        assertEquals("SHA256withECDSA", material.certificate.sigAlgName)
        assertEquals("192.168.100.70", material.ipAddress)

        // SubjectAlternativeName must contain the IPv4 address (type 7)
        val sans = material.certificate.subjectAlternativeNames
        assertNotNull(sans)
        assertTrue(sans.any { it.size >= 2 && it[0] == 7 && it[1] == "192.168.100.70" })

        // PKCS#12 round-trip with matching IP & password
        val password = "test-strong-passphrase".toCharArray()
        val pkcs12 = PcControlTls.saveToPkcs12(material, password)
        val loaded = PcControlTls.loadFromPkcs12(pkcs12, password, expectedIp = ip, nowMs = nowMs)
        assertNotNull(loaded)
        assertEquals(material.sha256FingerprintHex, loaded!!.sha256FingerprintHex)

        // Wrong password fails closed
        assertNull(PcControlTls.loadFromPkcs12(pkcs12, "wrong".toCharArray(), expectedIp = ip, nowMs = nowMs))

        // Different LAN IP invalidates persisted certificate so a fresh SAN cert is generated
        val otherIp = InetAddress.getByName("192.168.100.71") as Inet4Address
        assertNull(PcControlTls.loadFromPkcs12(pkcs12, password, expectedIp = otherIp, nowMs = nowMs))

        // Certificate with < 7 days remaining triggers regeneration
        val nearExpiry = material.notAfterEpochMs - (2L * 24L * 60L * 60L * 1_000L)
        assertNull(PcControlTls.loadFromPkcs12(pkcs12, password, expectedIp = ip, nowMs = nearExpiry))

        // Fresh generation creates a distinct TLS identity (used for rotation)
        val rotated = PcControlTls.generate(ipAddress = ip, nowMs = nowMs)
        assertNotEquals(material.sha256FingerprintHex, rotated.sha256FingerprintHex)
    }

    @Test
    fun relayListenerStatePreservesTlsFingerprint() {
        val fp = "0123456789abcdef".repeat(4)
        val encoded = PcControlRelay.encodeListenerState(
            PcControlRelay.ListenerState(
                state = "listening",
                address = "192.168.100.70",
                reason = "",
                tlsFingerprint = fp,
            ),
        )
        val decoded = PcControlRelay.decodeListenerState(encoded)
        assertEquals("listening", decoded.state)
        assertEquals("192.168.100.70", decoded.address)
        assertEquals(fp, decoded.tlsFingerprint)
    }

    @Test
    fun httpsServerAcceptsPinnedClientRejectsWrongPinAndRejectsPlainHttp() {
        val lanSelection = PcControlLanAddress.select()
        if (lanSelection is PcControlLanAddress.Selection.Available) {
            verifyHttpServerOverTls(lanSelection.address)
        } else {
            // Fallback for CI hosts without an RFC1918 NIC: verify the generated
            // SSLContext + SSLServerSocket TLS handshake and plain-HTTP rejection on loopback.
            verifyRawTlsSocketOnLoopback()
        }
    }

    private fun verifyHttpServerOverTls(lanAddress: Inet4Address) {
        val tls = PcControlTls.generate(ipAddress = lanAddress)
        val handlerCalls = AtomicInteger(0)
        val server = PcControlHttpServer(
            handler = PcControlHttpHandler { request ->
                handlerCalls.incrementAndGet()
                PcControlHttpResponse(
                    status = 200,
                    body = "{\"ok\":true,\"path\":\"${request.path}\"}".toByteArray(Charsets.UTF_8),
                    contentType = "application/json; charset=utf-8",
                )
            },
            port = 0,
            sslContext = tls.sslContext,
        )
        server.start(lanAddress)
        try {
            assertTrue(server.isRunning)
            assertTrue(server.isTlsEnabled)
            val port = server.boundPort
            assertTrue(port > 0)

            // 1. Pinned TLS client matching phone certificate SHA-256 fingerprint succeeds
            val pinnedContext = PcControlTls.pinnedClientSslContext(tls.sha256FingerprintHex)
            (pinnedContext.socketFactory.createSocket(lanAddress, port) as SSLSocket).use { socket ->
                socket.soTimeout = 5_000
                socket.startHandshake()
                assertTrue(socket.session.protocol in setOf("TLSv1.2", "TLSv1.3"))
                val out = socket.getOutputStream()
                out.write(
                    (
                        "GET /api/auth/status HTTP/1.1\r\n" +
                            "Host: ${lanAddress.hostAddress}:$port\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII),
                )
                out.flush()
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue("Expected HTTP 200 over TLS, got: $response", response.startsWith("HTTP/1.1 200"))
                assertTrue(
                    "Expected Strict-Transport-Security header",
                    response.contains("Strict-Transport-Security:"),
                )
                assertTrue(response.contains("\"ok\":true"))
            }
            assertEquals(1, handlerCalls.get())

            // 2. Wrong certificate fingerprint is rejected during TLS handshake
            val wrongPinContext = PcControlTls.pinnedClientSslContext("f".repeat(64))
            var handshakeRejected = false
            try {
                (wrongPinContext.socketFactory.createSocket(lanAddress, port) as SSLSocket).use { socket ->
                    socket.soTimeout = 5_000
                    socket.startHandshake()
                }
            } catch (_: SSLHandshakeException) {
                handshakeRejected = true
            }
            assertTrue("Wrong certificate fingerprint must be rejected", handshakeRejected)
            assertEquals(1, handlerCalls.get())

            // 3. Plain HTTP request submitting pairing credentials must NEVER reach the handler or return HTTP
            Socket(lanAddress, port).use { plainSocket ->
                plainSocket.soTimeout = 3_000
                val payload = "{\"code\":\"ABCD-2345\"}"
                plainSocket.getOutputStream().write(
                    (
                        "POST /api/auth/pair HTTP/1.1\r\n" +
                            "Host: ${lanAddress.hostAddress}:$port\r\n" +
                            "X-Linkora-Panel: 1\r\n" +
                            "Content-Length: ${payload.length}\r\n\r\n" +
                            payload
                        ).toByteArray(Charsets.US_ASCII),
                )
                plainSocket.getOutputStream().flush()
                val rawReply = runCatching {
                    BufferedReader(InputStreamReader(plainSocket.getInputStream())).readLine()
                }.getOrNull().orEmpty()
                assertFalse(
                    "Plain HTTP must never receive an HTTP response from the TLS server",
                    rawReply.startsWith("HTTP/"),
                )
            }
            assertEquals("Plain HTTP must never invoke the HTTP handler", 1, handlerCalls.get())
        } finally {
            server.stop()
        }
    }

    private fun verifyRawTlsSocketOnLoopback() {
        val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
        val tls = PcControlTls.generate(ipAddress = loopback)
        val serverSocket = (tls.sslContext.serverSocketFactory.createServerSocket(0, 4, loopback) as SSLServerSocket)
        serverSocket.enabledProtocols = serverSocket.supportedProtocols
            .filter { it == "TLSv1.3" || it == "TLSv1.2" }
            .toTypedArray()
        val acceptThread = Thread {
            repeat(2) {
                runCatching {
                    (serverSocket.accept() as SSLSocket).use { client ->
                        client.soTimeout = 3_000
                        client.startHandshake()
                        client.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                        client.getOutputStream().flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val pinned = PcControlTls.pinnedClientSslContext(tls.sha256FingerprintHex)
            (pinned.socketFactory.createSocket(loopback, serverSocket.localPort) as SSLSocket).use { s ->
                s.soTimeout = 3_000
                s.startHandshake()
                assertEquals("OK", BufferedReader(InputStreamReader(s.getInputStream())).readLine())
            }
            Socket(loopback, serverSocket.localPort).use { plain ->
                plain.soTimeout = 2_000
                plain.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray(Charsets.US_ASCII))
                plain.getOutputStream().flush()
                val line = runCatching {
                    BufferedReader(InputStreamReader(plain.getInputStream())).readLine()
                }.getOrNull().orEmpty()
                assertFalse(line.startsWith("HTTP/"))
            }
        } finally {
            runCatching { serverSocket.close() }
            acceptThread.join(2_000)
        }
    }
}
