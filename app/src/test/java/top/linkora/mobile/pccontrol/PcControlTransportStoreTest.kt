package top.linkora.mobile.pccontrol

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.transport.PanelPairOutcome
import top.linkora.pccontrol.contract.transport.PanelSessionValidation
import top.linkora.pccontrol.contract.transport.PcControlPanelSecurityConfig
import top.linkora.pccontrol.contract.transport.PcControlPanelSessionAuthenticator
import java.util.Base64

class PcControlTransportStoreTest {
    private val tlsFp1 = "a".repeat(64)
    private val tlsFp2 = "b".repeat(64)

    @Test
    fun setRequireBrowserPairingCommitsSettingRevocationTransportRotationAndPairingRemovalAtomically() {
        val prefs = InMemorySharedPreferences()
        val sealer = TestSealer()
        val store = PcControlTransportStore(prefs, sealer)

        assertTrue(store.panelSecurityConfig().requirePairing)
        assertTrue(store.panelSecurityConfig().useHttps)

        // Pair a session and open a fresh pairing code
        val firstWindow = store.openPairingWindow(nowMs = 1_000L)
        val paired = store.redeemPanelPairingCode(
            rawCode = firstWindow.code,
            rawClientName = "Laptop",
            tlsFingerprint = tlsFp1,
            nowMs = 2_000L,
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        ) as PanelPairOutcome.Paired
        val originalTransportId = store.transportId(createIfMissing = false)
        val openWindow = store.openPairingWindow(nowMs = 3_000L)
        assertNotNull(store.activePairingCode(nowMs = 3_500L))
        assertEquals(1, store.activePanelSessions(nowMs = 3_500L).size)

        // Disable pairing: MUST execute in ONE single durable commit
        prefs.commitCount = 0
        assertTrue(store.setRequireBrowserPairing(false))
        assertEquals(
            "Security-mode transition must persist setting + invalidations in one atomic commit",
            1,
            prefs.commitCount,
        )

        // Simulate process restart with a brand-new store over the same durable storage
        val restartedAfterDisable = PcControlTransportStore(prefs, sealer)
        assertFalse(restartedAfterDisable.panelSecurityConfig().requirePairing)
        assertTrue(restartedAfterDisable.panelSecurityConfig().useHttps)
        assertNull(restartedAfterDisable.activePairingCode(nowMs = 4_000L))
        assertTrue(restartedAfterDisable.activePanelSessions(nowMs = 4_000L).isEmpty())
        assertNotEquals(originalTransportId, restartedAfterDisable.transportId(createIfMissing = false))

        // Toggle pairing back ON after restart: old session & old pairing code MUST remain dead
        prefs.commitCount = 0
        assertTrue(restartedAfterDisable.setRequireBrowserPairing(true))
        assertEquals(1, prefs.commitCount)

        val restartedAfterReenable = PcControlTransportStore(prefs, sealer)
        assertTrue(restartedAfterReenable.panelSecurityConfig().requirePairing)
        assertNull(restartedAfterReenable.activePairingCode(nowMs = 5_000L))

        val authResult = PcControlPanelSessionAuthenticator.authenticate(
            rawToken = paired.sessionToken,
            currentTransportId = restartedAfterReenable.transportId(createIfMissing = false),
            currentTlsFingerprint = tlsFp1,
            lookupByHash = restartedAfterReenable::findPanelSessionByTokenHash,
            nowMs = 5_000L,
            currentTransportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        )
        assertTrue("Old session must remain revoked after toggle off/on + restart", authResult is PanelSessionValidation.Revoked)

        val replayPair = restartedAfterReenable.redeemPanelPairingCode(
            rawCode = openWindow.code,
            rawClientName = "Replay",
            tlsFingerprint = tlsFp1,
            nowMs = 5_000L,
        )
        assertTrue(replayPair is PanelPairOutcome.Rejected)
        assertEquals("panel_pairing_closed", (replayPair as PanelPairOutcome.Rejected).errorCode)
    }

    @Test
    fun setUseHttpsCommitsSettingTlsClearRevocationTransportRotationAndPairingRemovalAtomically() {
        val prefs = InMemorySharedPreferences()
        val sealer = TestSealer()
        val store = PcControlTransportStore(prefs, sealer)

        store.setListenerState(
            state = "listening",
            address = "192.168.100.69",
            reason = "",
            nowMs = 1_000L,
            tlsFingerprint = tlsFp1,
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        )
        val win1 = store.openPairingWindow(nowMs = 1_000L)
        val paired = store.redeemPanelPairingCode(
            rawCode = win1.code,
            rawClientName = "HTTPS Browser",
            tlsFingerprint = tlsFp1,
            nowMs = 2_000L,
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        ) as PanelPairOutcome.Paired
        val originalTransportId = store.transportId(createIfMissing = false)
        val openWindow = store.openPairingWindow(nowMs = 3_000L)
        assertEquals(tlsFp1, store.listenerState().tlsFingerprint)

        // Disable HTTPS: MUST execute in ONE single durable commit including clearing stale TLS fingerprint
        prefs.commitCount = 0
        assertTrue(store.setUseHttps(false))
        assertEquals(
            "HTTPS mode transition must persist setting + TLS clear + invalidations in one atomic commit",
            1,
            prefs.commitCount,
        )

        // Simulate process restart with a fresh store instance
        val restartedHttp = PcControlTransportStore(prefs, sealer)
        assertFalse(restartedHttp.panelSecurityConfig().useHttps)
        assertTrue(restartedHttp.panelSecurityConfig().requirePairing)
        assertEquals("", restartedHttp.listenerState().tlsFingerprint)
        assertNull(restartedHttp.activePairingCode(nowMs = 4_000L))
        assertTrue(restartedHttp.activePanelSessions(nowMs = 4_000L).isEmpty())
        assertNotEquals(originalTransportId, restartedHttp.transportId(createIfMissing = false))

        // Toggle HTTPS back ON with the same persisted TLS certificate: old session & pairing code remain dead
        prefs.commitCount = 0
        assertTrue(restartedHttp.setUseHttps(true))
        assertEquals(1, prefs.commitCount)

        val restartedHttps = PcControlTransportStore(prefs, sealer)
        assertTrue(restartedHttps.panelSecurityConfig().useHttps)
        restartedHttps.setListenerState(
            state = "listening",
            address = "192.168.100.69",
            reason = "",
            nowMs = 5_000L,
            tlsFingerprint = tlsFp1,
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        )

        val authResult = PcControlPanelSessionAuthenticator.authenticate(
            rawToken = paired.sessionToken,
            currentTransportId = restartedHttps.transportId(createIfMissing = false),
            currentTlsFingerprint = tlsFp1,
            lookupByHash = restartedHttps::findPanelSessionByTokenHash,
            nowMs = 6_000L,
            currentTransportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        )
        assertTrue("Old HTTPS session must remain revoked even if same TLS cert is reused", authResult is PanelSessionValidation.Revoked)

        val replayPair = restartedHttps.redeemPanelPairingCode(
            rawCode = openWindow.code,
            rawClientName = "Replay",
            tlsFingerprint = tlsFp1,
            nowMs = 6_000L,
        )
        assertTrue(replayPair is PanelPairOutcome.Rejected)
        assertEquals("panel_pairing_closed", (replayPair as PanelPairOutcome.Rejected).errorCode)
    }

    @Test
    fun failedDurableCommitReportsFalseAndLeavesPersistedStateIntact() {
        val prefs = InMemorySharedPreferences()
        val sealer = TestSealer()
        val store = PcControlTransportStore(prefs, sealer)

        val win = store.openPairingWindow(nowMs = 1_000L)
        val paired = store.redeemPanelPairingCode(
            rawCode = win.code,
            rawClientName = "Browser",
            tlsFingerprint = tlsFp1,
            nowMs = 2_000L,
        ) as PanelPairOutcome.Paired
        val originalTransportId = store.transportId(createIfMissing = false)
        val activeWindow = store.openPairingWindow(nowMs = 3_000L)

        // Commit failure on setRequireBrowserPairing(false) must return false and mutate nothing
        prefs.commitCount = 0
        prefs.failNextCommit = true
        assertFalse(store.setRequireBrowserPairing(false))
        assertEquals("Failed transition is followed by an in-memory rollback", 2, prefs.commitCount)
        assertTrue("Failed commit must restore the live in-memory mode", store.panelSecurityConfig().requirePairing)
        val afterPairingFail = PcControlTransportStore(prefs.reopen(), sealer)
        assertTrue(afterPairingFail.panelSecurityConfig().requirePairing)
        assertEquals(originalTransportId, afterPairingFail.transportId(createIfMissing = false))
        assertEquals(activeWindow.code, afterPairingFail.activePairingCode(nowMs = 3_500L))
        assertEquals(1, afterPairingFail.activePanelSessions(nowMs = 3_500L).size)

        // Commit failure on setUseHttps(false) must return false and mutate nothing
        prefs.commitCount = 0
        prefs.failNextCommit = true
        assertFalse(store.setUseHttps(false))
        assertEquals("Failed transition is followed by an in-memory rollback", 2, prefs.commitCount)
        assertTrue("Failed commit must restore the live in-memory mode", store.panelSecurityConfig().useHttps)
        val afterHttpsFail = PcControlTransportStore(prefs.reopen(), sealer)
        assertTrue(afterHttpsFail.panelSecurityConfig().useHttps)
        assertEquals(originalTransportId, afterHttpsFail.transportId(createIfMissing = false))
        assertEquals(activeWindow.code, afterHttpsFail.activePairingCode(nowMs = 3_500L))
        assertNotNull(afterHttpsFail.findPanelSessionByTokenHash(paired.session.tokenHash))
        assertFalse(afterHttpsFail.findPanelSessionByTokenHash(paired.session.tokenHash)!!.revoked)
    }

    @Test
    fun sealerFailureFailsClosedWithoutMutatingModeOrCommitting() {
        val prefs = InMemorySharedPreferences()
        val workingSealer = TestSealer()
        val store = PcControlTransportStore(prefs, workingSealer)
        store.openPairingWindow(nowMs = 1_000L)

        val failingStore = PcControlTransportStore(
            prefs,
            object : SecretSealer {
                override fun encrypt(plaintext: ByteArray): SealedSecret? = null
                override fun decrypt(value: String, iv: String): ByteArray? = workingSealer.decrypt(value, iv)
            },
        )
        prefs.commitCount = 0
        assertFalse(failingStore.setRequireBrowserPairing(false))
        assertFalse(failingStore.setUseHttps(false))
        assertEquals("Sealer failure must abort before committing any preference", 0, prefs.commitCount)
        assertTrue(failingStore.panelSecurityConfig().requirePairing)
        assertTrue(failingStore.panelSecurityConfig().useHttps)
    }

    @Test
    fun updateListenerStateAndDetectTlsChangeCommitsStateAndInvalidationAtomically() {
        val prefs = InMemorySharedPreferences()
        val sealer = TestSealer()
        val store = PcControlTransportStore(prefs, sealer)

        store.updateListenerStateAndDetectTlsChange(
            state = "listening",
            address = "192.168.100.69",
            reason = "",
            tlsFingerprint = tlsFp1,
            nowMs = 1_000L,
            transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
        )
        val win = store.openPairingWindow(nowMs = 1_000L)
        val paired = store.redeemPanelPairingCode(
            rawCode = win.code,
            rawClientName = "Browser",
            tlsFingerprint = tlsFp1,
            nowMs = 2_000L,
        ) as PanelPairOutcome.Paired
        val priorTransportId = store.transportId(createIfMissing = false)
        store.openPairingWindow(nowMs = 2_500L)

        prefs.commitCount = 0
        assertTrue(
            store.updateListenerStateAndDetectTlsChange(
                state = "listening",
                address = "192.168.100.69",
                reason = "",
                tlsFingerprint = tlsFp2,
                nowMs = 3_000L,
                transportScheme = PcControlPanelSecurityConfig.SCHEME_HTTPS,
            ),
        )
        assertEquals("TLS identity change must commit listener state + revocation atomically", 1, prefs.commitCount)

        val restarted = PcControlTransportStore(prefs, sealer)
        assertEquals(tlsFp2, restarted.listenerState().tlsFingerprint)
        assertNull(restarted.activePairingCode(nowMs = 3_500L))
        assertNotEquals(priorTransportId, restarted.transportId(createIfMissing = false))
        assertTrue(restarted.findPanelSessionByTokenHash(paired.session.tokenHash)!!.revoked)
    }

    private class TestSealer : SecretSealer {
        override fun encrypt(plaintext: ByteArray): SealedSecret = SealedSecret(
            value = Base64.getEncoder().encodeToString(plaintext),
            iv = "test-iv",
        )

        override fun decrypt(value: String, iv: String): ByteArray? = runCatching {
            Base64.getDecoder().decode(value)
        }.getOrNull()
    }

    private class InMemorySharedPreferences(initial: Map<String, Any> = emptyMap()) : SharedPreferences {
        private val data = LinkedHashMap<String, Any>(initial)
        private var durableData = LinkedHashMap(data)
        var commitCount = 0
        var failNextCommit = false

        fun reopen() = InMemorySharedPreferences(durableData)

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val puts = LinkedHashMap<String, Any?>()
            private val removes = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { puts[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { puts[key] = values }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { puts[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { puts[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { puts[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { puts[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply {
                puts.remove(key)
                removes.add(key)
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                commitCount += 1
                if (clearAll) data.clear()
                removes.forEach { data.remove(it) }
                puts.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
                if (failNextCommit) {
                    failNextCommit = false
                    return false
                }
                durableData = LinkedHashMap(data)
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }
}
