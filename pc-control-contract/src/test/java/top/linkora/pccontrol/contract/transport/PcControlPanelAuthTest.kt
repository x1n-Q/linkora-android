package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PcControlPanelAuthTest {
    private val tlsFp1 = "a".repeat(64)
    private val tlsFp2 = "b".repeat(64)

    @Test
    fun extractsBearerAndSessionHeadersAndRoundTripsRelayEnvelope() {
        val token = "lkp_abcdefghijklmnopqrstuvwxyz0123456789ABCDEF"
        assertEquals(
            token,
            PanelAuthHeader.extractBearerToken(mapOf("authorization" to "Bearer $token")),
        )
        assertEquals(
            token,
            PanelAuthHeader.extractBearerToken(mapOf("authorization" to "bearer   $token  ")),
        )
        assertEquals(
            token,
            PanelAuthHeader.extractBearerToken(mapOf(PcControlTransport.HEADER_PANEL_SESSION to token)),
        )
        assertNull(PanelAuthHeader.extractBearerToken(emptyMap()))
        assertNull(PanelAuthHeader.extractBearerToken(mapOf("authorization" to "Basic dXNlcjpwYXNz")))
        assertNull(PanelAuthHeader.extractBearerToken(mapOf("authorization" to "Bearer bad\ntoken")))

        val withToken = PanelAuthHeader.encodeRelayEnvelope(tlsFp1, token)
        val decodedWithToken = PanelAuthHeader.decodeRelayAuth(withToken)
        assertEquals(tlsFp1, decodedWithToken.tlsFingerprint)
        assertEquals(token, decodedWithToken.sessionToken)

        val tlsOnly = PanelAuthHeader.encodeRelayEnvelope(tlsFp1, null)
        val decodedTlsOnly = PanelAuthHeader.decodeRelayAuth(tlsOnly)
        assertEquals(PcControlPanelSecurityConfig.SCHEME_HTTPS, decodedTlsOnly.transportScheme)
        assertEquals(tlsFp1, decodedTlsOnly.tlsFingerprint)
        assertNull(decodedTlsOnly.sessionToken)

        val httpWithToken = PanelAuthHeader.encodeHttpRelayEnvelope(token)
        val decodedHttpWithToken = PanelAuthHeader.decodeRelayAuth(httpWithToken)
        assertEquals(PcControlPanelSecurityConfig.SCHEME_HTTP, decodedHttpWithToken.transportScheme)
        assertNull(decodedHttpWithToken.tlsFingerprint)
        assertEquals(token, decodedHttpWithToken.sessionToken)

        val httpNoToken = PanelAuthHeader.encodeHttpRelayEnvelope(null)
        val decodedHttpNoToken = PanelAuthHeader.decodeRelayAuth(httpNoToken)
        assertEquals(PcControlPanelSecurityConfig.SCHEME_HTTP, decodedHttpNoToken.transportScheme)
        assertNull(decodedHttpNoToken.tlsFingerprint)
        assertNull(decodedHttpNoToken.sessionToken)

        // Malformed envelopes without a recognized transport prefix must decode to null scheme & fingerprint
        assertNull(PanelAuthHeader.decodeRelayAuth("").transportScheme)
        assertNull(PanelAuthHeader.decodeRelayAuth("panel-session:$token").transportScheme)
        assertNull(PanelAuthHeader.decodeRelayAuth("panel-tls:not-valid-hex").tlsFingerprint)
    }

    @Test
    fun securityConfigDefaultsAndWarningsCoverAllFourCombinations() {
        val defaultCfg = PcControlPanelSecurityConfig()
        assertTrue(defaultCfg.requirePairing)
        assertTrue(defaultCfg.useHttps)
        assertEquals("https", defaultCfg.transportScheme)
        assertTrue(defaultCfg.activeWarnings().isEmpty())

        val httpsNoPairing = PcControlPanelSecurityConfig(requirePairing = false, useHttps = true)
        assertEquals(1, httpsNoPairing.activeWarnings().size)
        assertTrue(httpsNoPairing.activeWarnings()[0].contains("same local network", ignoreCase = true))

        val httpWithPairing = PcControlPanelSecurityConfig(requirePairing = true, useHttps = false)
        assertEquals("http", httpWithPairing.transportScheme)
        assertEquals(1, httpWithPairing.activeWarnings().size)
        assertTrue(httpWithPairing.activeWarnings()[0].contains("session tokens", ignoreCase = true))
        assertTrue(httpWithPairing.activeWarnings()[0].contains("observed or altered", ignoreCase = true))

        val httpNoPairing = PcControlPanelSecurityConfig(requirePairing = false, useHttps = false)
        assertEquals(2, httpNoPairing.activeWarnings().size)
        assertTrue(httpNoPairing.activeWarnings().any { it.contains("Unencrypted HTTP", ignoreCase = true) })
        assertTrue(httpNoPairing.activeWarnings().any { it.contains("Browser pairing is disabled", ignoreCase = true) })

        // Relay TransportPolicy and HTTP ListenerState strip TLS fingerprint
        val policyFalse = PcControlRelay.decodeTransportPolicy(
            PcControlRelay.encodeTransportPolicy(PcControlRelay.TransportPolicy(useHttps = false)),
        )
        assertEquals(false, policyFalse?.useHttps)
        val httpListener = PcControlRelay.decodeListenerState(
            PcControlRelay.encodeListenerState(
                PcControlRelay.ListenerState(
                    state = "listening",
                    address = "192.168.100.69",
                    reason = "",
                    tlsFingerprint = tlsFp1,
                    transportScheme = "http",
                ),
            ),
        )
        assertEquals("http", httpListener.transportScheme)
        assertEquals("", httpListener.tlsFingerprint)
    }

    @Test
    fun httpPairedSessionIsBoundToHttpAndRejectedUnderHttps() {
        val store = InMemoryPairingStore(transportId = "gen-http")
        store.open("WXYZ6789", expiresAtEpochMs = 60_000L)
        val paired = store.redeem(
            rawCode = "WXYZ-6789",
            rawClientName = "HTTP Client",
            tlsFingerprint = "",
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTP,
            nowMs = 10_000L,
        ) as PanelPairOutcome.Paired

        assertEquals(PcControlPanelSecurityConfig.SCHEME_HTTP, paired.session.transportScheme)
        assertEquals("", paired.session.tlsFingerprint)

