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

        // Valid over HTTP
        assertTrue(
            PcControlPanelSessionAuthenticator.authenticate(
                rawToken = paired.sessionToken,
                currentTransportId = "gen-http",
                currentTlsFingerprint = "",
                lookupByHash = { store.sessions[it] },
                nowMs = 20_000L,
                currentTransportScheme = PcControlPanelSecurityConfig.SCHEME_HTTP,
            ) is PanelSessionValidation.Valid,
        )
        // Rejected as Revoked when HTTPS is enabled
        assertTrue(
            PcControlPanelSessionAuthenticator.authenticate(
                rawToken = paired.sessionToken,
                currentTransportId = "gen-http",
                currentTlsFingerprint = tlsFp1,
                lookupByHash = { store.sessions[it] },
                nowMs = 20_000L,
                currentTransportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
            ) is PanelSessionValidation.Revoked,
        )
    }

    @Test
    fun atomicRedemptionEnforcesTlsActiveWindowRateLimitSingleUseAndConstantTimeMatch() {
        val store = InMemoryPairingStore()

        // 0. Missing/invalid TLS identity -> 403 panel_tls_required
        store.open("ABCD2345", expiresAtEpochMs = 10_000L)
        val noTls = store.redeem("ABCD-2345", "Laptop", tlsFingerprint = "", nowMs = 1_000L)
        assertTrue(noTls is PanelPairOutcome.Rejected)
        assertEquals(403, (noTls as PanelPairOutcome.Rejected).status)
        assertEquals("panel_tls_required", noTls.errorCode)

        // 1. Pairing closed -> 403 panel_pairing_closed
        store.close()
        val closedOutcome = store.redeem("ABCD-2345", "Laptop", tlsFp1, nowMs = 1_000L)
        assertTrue(closedOutcome is PanelPairOutcome.Rejected)
        assertEquals(403, (closedOutcome as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_closed", closedOutcome.errorCode)

        // 2. Expired window -> 403 panel_pairing_closed
        store.open("ABCD2345", expiresAtEpochMs = 2_000L)
        val expiredOutcome = store.redeem("ABCD-2345", "Laptop", tlsFp1, nowMs = 2_000L)
        assertTrue(expiredOutcome is PanelPairOutcome.Rejected)
        assertEquals(403, (expiredOutcome as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_closed", expiredOutcome.errorCode)

        // 3. Wrong code -> 403 panel_pairing_invalid, increments attempts atomically
        store.open("ABCD2345", expiresAtEpochMs = 10_000L)
        val badOutcome = store.redeem("ZZZZ-9999", "Laptop", tlsFp1, nowMs = 1_000L, maxAttempts = 2)
        assertTrue(badOutcome is PanelPairOutcome.Rejected)
        assertEquals(403, (badOutcome as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_invalid", badOutcome.errorCode)

        // 4. Valid normalized code (lowercase + hyphen) -> Paired + consumes window in same transaction
        val okOutcome = store.redeem("abcd-2345", "Firefox on Linux", tlsFp1, nowMs = 2_000L, maxAttempts = 2)
        assertTrue(okOutcome is PanelPairOutcome.Paired)
        val paired = okOutcome as PanelPairOutcome.Paired
        assertNull(store.window)
        assertTrue(paired.sessionToken.startsWith(PcControlPanelSessionAuthenticator.TOKEN_PREFIX))
        assertEquals("Firefox on Linux", paired.session.clientName)
        assertEquals(tlsFp1, paired.session.tlsFingerprint)
        assertEquals(PcControlCrypto.sha256Hex(paired.sessionToken), paired.session.tokenHash)
        assertEquals(2_000L + PcControlTransport.PANEL_SESSION_TTL_MS, paired.session.expiresAtEpochMs)

        // 5. Replay immediately after success -> 403 panel_pairing_closed
        val replayOutcome = store.redeem("abcd-2345", "Replay", tlsFp1, nowMs = 2_001L, maxAttempts = 2)
        assertTrue(replayOutcome is PanelPairOutcome.Rejected)
        assertEquals(403, (replayOutcome as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_closed", replayOutcome.errorCode)

        // 6. Exhausted attempt budget -> 429 panel_pairing_locked (even if valid code arrives next)
        store.open("EFGH6789", expiresAtEpochMs = 10_000L)
        val wrong1 = store.redeem("XXXX-1111", "Brute", tlsFp1, nowMs = 3_000L, maxAttempts = 2)
        assertEquals(403, (wrong1 as PanelPairOutcome.Rejected).status)
        val wrong2 = store.redeem("XXXX-2222", "Brute", tlsFp1, nowMs = 3_001L, maxAttempts = 2)
        assertEquals(429, (wrong2 as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_locked", wrong2.errorCode)
        val afterLock = store.redeem("EFGH-6789", "Legit", tlsFp1, nowMs = 3_002L, maxAttempts = 2)
        assertEquals(429, (afterLock as PanelPairOutcome.Rejected).status)
        assertEquals("panel_pairing_locked", afterLock.errorCode)
    }

    @Test
    fun concurrentPairingRedemptionAllowsExactlyOneWinner() {
        val store = InMemoryPairingStore()
        store.open("WXYZ2345", expiresAtEpochMs = 60_000L)

        val threadCount = 24
        val executor = Executors.newFixedThreadPool(threadCount)
        val ready = CountDownLatch(threadCount)
        val go = CountDownLatch(1)
        try {
            val futures = (0 until threadCount).map { index ->
                executor.submit<PanelPairOutcome> {
                    ready.countDown()
                    go.await(5, TimeUnit.SECONDS)
                    store.redeem(
                        rawCode = "WXYZ-2345",
                        rawClientName = "Browser-$index",
                        tlsFingerprint = tlsFp1,
                        nowMs = 5_000L,
                    )
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()

            val outcomes = futures.map { it.get(10, TimeUnit.SECONDS) }
            val winners = outcomes.filterIsInstance<PanelPairOutcome.Paired>()
            val rejected = outcomes.filterIsInstance<PanelPairOutcome.Rejected>()

            assertEquals("Exactly one concurrent caller may redeem a single-use code", 1, winners.size)
            assertEquals(threadCount - 1, rejected.size)
            assertTrue(
                "All losing concurrent callers must see panel_pairing_closed",
                rejected.all { it.status == 403 && it.errorCode == "panel_pairing_closed" },
            )
            assertEquals(1, store.sessions.size)
            assertNull(store.window)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun authenticateDistinguishesMissingInvalidValidExpiredRevokedAndTlsIdentityChangedSessions() {
        val store = InMemoryPairingStore(transportId = "gen-1")
        store.open("ABCD2345", expiresAtEpochMs = 60_000L)
        val pairOutcome = store.redeem(
            rawCode = "ABCD-2345",
            rawClientName = "Curl QA",
            tlsFingerprint = tlsFp1,
            nowMs = 10_000L,
            sessionTtlMs = 60_000L,
        ) as PanelPairOutcome.Paired

        fun lookup(hash: String): PcControlPanelSession? = store.sessions[hash]

        // Missing
        assertTrue(
            PcControlPanelSessionAuthenticator.authenticate(null, "gen-1", tlsFp1, ::lookup, 15_000L)
                is PanelSessionValidation.Missing,
        )
        // Malformed / unknown
        assertTrue(
            PcControlPanelSessionAuthenticator.authenticate("short", "gen-1", tlsFp1, ::lookup, 15_000L)
                is PanelSessionValidation.Invalid,
        )
        assertTrue(
            PcControlPanelSessionAuthenticator.authenticate(
                "lkp_${"A".repeat(43)}",
                "gen-1",
                tlsFp1,
                ::lookup,
                15_000L,
            ) is PanelSessionValidation.Invalid,
        )
        // Valid before expiry with matching transportId and TLS identity
        val valid = PcControlPanelSessionAuthenticator.authenticate(
            pairOutcome.sessionToken,
            "gen-1",
            tlsFp1,
            ::lookup,
            69_999L,
        )
        assertTrue(valid is PanelSessionValidation.Valid)

        // Expired at exact TTL boundary
        val expired = PcControlPanelSessionAuthenticator.authenticate(
            pairOutcome.sessionToken,
            "gen-1",
            tlsFp1,
            ::lookup,
            70_000L,
        )
        assertTrue(expired is PanelSessionValidation.Expired)
        assertEquals("panel_session_expired", expired.errorCode)

        // Revoked via transport identity change (TLS certificate rotation)
        val tlsRotated = PcControlPanelSessionAuthenticator.authenticate(
            pairOutcome.sessionToken,
            "gen-1",
            tlsFp2,
            ::lookup,
            20_000L,
        )
        assertTrue(tlsRotated is PanelSessionValidation.Revoked)
        assertEquals("panel_session_revoked", tlsRotated.errorCode)

        // Revoked via transport generation rotation (revokeAll)
        val rotated = PcControlPanelSessionAuthenticator.authenticate(
            pairOutcome.sessionToken,
            "gen-2",
            tlsFp1,
            ::lookup,
            20_000L,
        )
        assertTrue(rotated is PanelSessionValidation.Revoked)
        assertEquals("panel_session_revoked", rotated.errorCode)

        // Revoked explicitly per-session
        store.sessions[pairOutcome.session.tokenHash] = pairOutcome.session.copy(revoked = true)
        val revoked = PcControlPanelSessionAuthenticator.authenticate(
            pairOutcome.sessionToken,
            "gen-1",
            tlsFp1,
            ::lookup,
            20_000L,
        )
        assertTrue(revoked is PanelSessionValidation.Revoked)
        assertEquals("panel_session_revoked", revoked.errorCode)
    }

    private class InMemoryPairingStore(private val transportId: String = "t-1") {
        private val lock = Any()
        var window: PanelPairingWindowState? = null
        val sessions = mutableMapOf<String, PcControlPanelSession>()

        fun open(code: String, expiresAtEpochMs: Long) = synchronized(lock) {
            window = PanelPairingWindowState(code = code, expiresAtEpochMs = expiresAtEpochMs, attempts = 0)
        }

        fun close() = synchronized(lock) {
            window = null
        }

        fun redeem(
            rawCode: String,
            rawClientName: String,
            tlsFingerprint: String,
            nowMs: Long,
            transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
            maxAttempts: Int = PcControlTransport.MAX_PAIRING_ATTEMPTS,
            sessionTtlMs: Long = PcControlTransport.PANEL_SESSION_TTL_MS,
        ): PanelPairOutcome = synchronized(lock) {
            val tx = object : PanelPairingTransaction {
                override fun readWindow(): PanelPairingWindowState? = window
                override fun writeAttempts(attempts: Int) {
                    window = window?.copy(attempts = attempts)
                }
                override fun ensureTransportId(): String = transportId
                override fun commitPairedSessionAndConsumeWindow(session: PcControlPanelSession): Boolean {
                    sessions[session.tokenHash] = session
                    window = null
                    return true
                }
            }
            PcControlPanelSessionAuthenticator.redeemAtomically(
                rawCode = rawCode,
                rawClientName = rawClientName,
                tlsFingerprint = tlsFingerprint,
                nowMs = nowMs,
                transaction = tx,
                transportScheme = transportScheme,
                random = SecureRandom(),
                maxAttempts = maxAttempts,
                sessionTtlMs = sessionTtlMs,
            )
        }
    }
}
