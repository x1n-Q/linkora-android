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

