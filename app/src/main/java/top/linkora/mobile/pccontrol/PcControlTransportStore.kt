package top.linkora.mobile.pccontrol

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.pccontrol.contract.transport.PanelPairOutcome
import top.linkora.pccontrol.contract.transport.PanelPairingTransaction
import top.linkora.pccontrol.contract.transport.PanelPairingWindowState
import top.linkora.pccontrol.contract.transport.PcControlAuditEvent
import top.linkora.pccontrol.contract.transport.PcControlCrypto
import top.linkora.pccontrol.contract.transport.PcControlPanelSecurityConfig
import top.linkora.pccontrol.contract.transport.PcControlPanelSession
import top.linkora.pccontrol.contract.transport.PcControlPanelSessionAuthenticator
import top.linkora.pccontrol.contract.transport.PcControlRedaction
import top.linkora.pccontrol.contract.transport.PcControlTls
import top.linkora.pccontrol.contract.transport.PcControlTransport
import top.linkora.pccontrol.contract.transport.PcControlTransportCapability
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One PC the user has paired. The secret itself never leaves encrypted storage. */
data class PcControlPairedClient(
    val clientId: String,
    val name: String,
    val pairedAtEpochMs: Long,
    val lastSeenAtEpochMs: Long?,
    val capabilities: Set<String> = setOf(PcControlTransportCapability.READ_ONLY_STATUS),
) {
    val canManageServers: Boolean
        get() = PcControlTransportCapability.MANAGE_SERVERS in capabilities
}

internal data class SealedSecret(val value: String, val iv: String)

internal interface SecretSealer {
    fun encrypt(plaintext: ByteArray): SealedSecret?
    fun decrypt(value: String, iv: String): ByteArray?
}

/**
 * Durable state of the local-only PC Control transport.
 *
 * Everything secret is AES-GCM sealed with an AndroidKeyStore key: device
 * secrets, the pairing code and the transport generation id. The only things
 * stored in the clear are names, timestamps, the audit ring and bounds counters,
 * none of which grant access.
 */
class PcControlTransportStore internal constructor(
    private val preferences: SharedPreferences,
    private val sealer: SecretSealer,
) {
    constructor(context: Context) : this(
        preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE),
        sealer = AndroidKeyStoreSecretSealer("${context.applicationContext.packageName}.pc-control-transport"),
    )

    private val lock = Any()

    // ---------------------------------------------------------------- clients

    fun pairedClients(): List<PcControlPairedClient> = synchronized(lock) {
        preferences.all.keys
            .filter { it.startsWith(PREFIX_NAME) }
            .mapNotNull { key ->
                val clientId = key.removePrefix(PREFIX_NAME)
                if (clientId.isEmpty() || preferences.getString("$PREFIX_SECRET$clientId", null) == null) {
                    null
                } else {
                    PcControlPairedClient(
                        clientId = clientId,
                        name = preferences.getString(key, clientId).orEmpty(),
                        pairedAtEpochMs = preferences.getLong("$PREFIX_CREATED$clientId", 0L),
                        lastSeenAtEpochMs = preferences.getLong("$PREFIX_SEEN$clientId", 0L)
                            .takeIf { it > 0L },
                        capabilities = parseCapabilities(preferences.getString("$PREFIX_CAPS$clientId", null)),
                    )
                }
            }
            .sortedBy { it.pairedAtEpochMs }
    }

    fun clientCapabilities(clientId: String): Set<String> = synchronized(lock) {
        if (preferences.getString("$PREFIX_SECRET$clientId", null) == null) return@synchronized emptySet()
        parseCapabilities(preferences.getString("$PREFIX_CAPS$clientId", null))
    }

    fun setClientCapabilities(clientId: String, capabilities: Set<String>): Boolean = synchronized(lock) {
        if (preferences.getString("$PREFIX_SECRET$clientId", null) == null) return@synchronized false
        val normalized = capabilities.filter { it in PcControlTransportCapability.ALL }.toSet() +
            PcControlTransportCapability.READ_ONLY_STATUS
        preferences.edit()
            .putString("$PREFIX_CAPS$clientId", normalized.sorted().joinToString(","))
            .commit()
        true
    }

    fun secret(clientId: String): ByteArray? = synchronized(lock) {
        decrypt(secretKeyOf(clientId), ivKeyOf(clientId))
    }

    fun saveClient(
        clientId: String,
        name: String,
        secret: ByteArray,
        nowMs: Long,
        capabilities: Set<String> = defaultPairingCapabilitiesLocked(),
    ): Boolean =
        synchronized(lock) {
            val existing = pairedClients()
            if (existing.none { it.clientId == clientId } &&
                existing.size >= PcControlTransport.MAX_PAIRED_CLIENTS
            ) {
                return@synchronized false
            }
            val sealed = encrypt(secret)
                ?: return@synchronized false
            val normalizedCaps = (capabilities.filter { it in PcControlTransportCapability.ALL }.toSet() +
                PcControlTransportCapability.READ_ONLY_STATUS).sorted().joinToString(",")
            val editor = preferences.edit()
                .putString("$PREFIX_NAME$clientId", sanitizeName(name))
                .putString(secretKeyOf(clientId), sealed.value)
                .putString(ivKeyOf(clientId), sealed.iv)
                .putString("$PREFIX_CAPS$clientId", normalizedCaps)
                .putLong("$PREFIX_CREATED$clientId", preferences.getLong("$PREFIX_CREATED$clientId", nowMs))
                .putLong("$PREFIX_SEEN$clientId", nowMs)
            editor.commit()
            true
        }

    fun markSeen(clientId: String, nowMs: Long) {
        if (clientId.isEmpty()) return
        preferences.edit().putLong("$PREFIX_SEEN$clientId", nowMs).apply()
    }

    fun removeClient(clientId: String): Boolean = synchronized(lock) {
        val known = pairedClients().any { it.clientId == clientId }
        preferences.edit()
            .remove("$PREFIX_NAME$clientId")
            .remove(secretKeyOf(clientId))
            .remove(ivKeyOf(clientId))
            .remove("$PREFIX_CAPS$clientId")
            .remove("$PREFIX_CREATED$clientId")
            .remove("$PREFIX_SEEN$clientId")
            .commit()
        known
    }

    fun removeAllClients() = synchronized(lock) {
        val editor = preferences.edit()
        pairedClients().forEach { client ->
            editor.remove("$PREFIX_NAME${client.clientId}")
                .remove(secretKeyOf(client.clientId))
                .remove(ivKeyOf(client.clientId))
                .remove("$PREFIX_CAPS${client.clientId}")
                .remove("$PREFIX_CREATED${client.clientId}")
                .remove("$PREFIX_SEEN${client.clientId}")
        }
        editor.remove(KEY_TRANSPORT_ID).remove(KEY_TRANSPORT_ID_IV).commit()
        revokeAllPanelSessions()
    }

    // -------------------------------------------------------------- transport

    /**
     * Public identifier of the current pairing generation. It is sent by the
     * PC in every request so a re-pair or a revoke invalidates old clients
     * immediately. Rotating it never needs the secret to be re-sent.
     */
    fun transportId(createIfMissing: Boolean): String = synchronized(lock) {
        val existing = decryptText(KEY_TRANSPORT_ID)
        if (existing != null) return@synchronized existing
        if (!createIfMissing) return@synchronized ""
        val (fresh, sealed) = prepareFreshSealedTransportIdLocked() ?: return@synchronized ""
        val committed = preferences.edit()
            .putString(KEY_TRANSPORT_ID, sealed.value)
            .putString(KEY_TRANSPORT_ID_IV, sealed.iv)
            .commit()
        if (committed) fresh else ""
    }

    fun rotateTransportId(): String = synchronized(lock) {
        val prepared = prepareFreshSealedTransportIdLocked()
        if (prepared == null) {
            preferences.edit().remove(KEY_TRANSPORT_ID).remove(KEY_TRANSPORT_ID_IV).commit()
            return@synchronized ""
        }
        val (fresh, sealed) = prepared
        val committed = preferences.edit()
            .putString(KEY_TRANSPORT_ID, sealed.value)
            .putString(KEY_TRANSPORT_ID_IV, sealed.iv)
            .commit()
        if (committed) fresh else ""
    }

    // ---------------------------------------------------------------- pairing

    data class PairingWindow(
        val code: String,
        val expiresAtEpochMs: Long,
        val attemptsLeft: Int,
        val allowManagement: Boolean = true,
    )

    fun openPairingWindow(nowMs: Long, allowManagement: Boolean = true): PairingWindow = synchronized(lock) {
        // The transport generation id must exist before the PC can sign requests.
        if (transportId(createIfMissing = true).isBlank()) {
            return@synchronized PairingWindow("", 0L, 0, allowManagement)
        }
        val code = top.linkora.pccontrol.contract.transport.PcControlPairing.generateCode(
            java.security.SecureRandom(),
        )
        val sealed = encrypt(code.toByteArray(Charsets.UTF_8))
            ?: return@synchronized PairingWindow("", 0L, 0, allowManagement)
        val committed = preferences.edit()
            .putString(KEY_PAIRING_CODE, sealed.value)
            .putString(KEY_PAIRING_IV, sealed.iv)
            .putLong(KEY_PAIRING_EXPIRES, nowMs + PcControlTransport.PAIRING_CODE_TTL_MS)
            .putInt(KEY_PAIRING_ATTEMPTS, 0)
            .putBoolean(KEY_PAIRING_ALLOW_MANAGE, allowManagement)
            .commit()
        if (!committed) {
            return@synchronized PairingWindow("", 0L, 0, allowManagement)
        }
        PairingWindow(
            code = code,
            expiresAtEpochMs = nowMs + PcControlTransport.PAIRING_CODE_TTL_MS,
            attemptsLeft = PcControlTransport.MAX_PAIRING_ATTEMPTS,
            allowManagement = allowManagement,
        )
    }

    fun activePairingCode(nowMs: Long): String? = synchronized(lock) {
        val expiresAt = preferences.getLong(KEY_PAIRING_EXPIRES, 0L)
        if (expiresAt <= nowMs) return@synchronized null
        if (preferences.getInt(KEY_PAIRING_ATTEMPTS, 0) >= PcControlTransport.MAX_PAIRING_ATTEMPTS) {
            return@synchronized null
        }
        decryptText(KEY_PAIRING_CODE)
    }

    /** Full detail of the open pairing window, for the settings screen. */
    fun pairingWindow(nowMs: Long): PairingWindow? = synchronized(lock) {
        val expiresAt = preferences.getLong(KEY_PAIRING_EXPIRES, 0L)
        if (expiresAt <= nowMs) return@synchronized null
        val attempts = preferences.getInt(KEY_PAIRING_ATTEMPTS, 0)
        val remaining = PcControlTransport.MAX_PAIRING_ATTEMPTS - attempts
        if (remaining <= 0) return@synchronized null
        val code = decryptText(KEY_PAIRING_CODE) ?: return@synchronized null
        val allowManage = preferences.getBoolean(KEY_PAIRING_ALLOW_MANAGE, true)
        PairingWindow(code, expiresAt, remaining, allowManage)
    }

    /** Records an attempt; returns false once the window is exhausted or closed. */
    fun notePairingAttempt(nowMs: Long): Boolean = synchronized(lock) {
        val expiresAt = preferences.getLong(KEY_PAIRING_EXPIRES, 0L)
        if (expiresAt <= nowMs) return@synchronized false
        val attempts = preferences.getInt(KEY_PAIRING_ATTEMPTS, 0) + 1
        preferences.edit()
            .putInt(KEY_PAIRING_ATTEMPTS, attempts)
            .commit()
        attempts <= PcControlTransport.MAX_PAIRING_ATTEMPTS
    }

    fun closePairingWindow() = synchronized(lock) {
        val editor = preferences.edit()
        removePairingWindowKeys(editor)
        editor.commit()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    // --------------------------------------------------- panel security config

    /**
     * Authoritative phone-side security posture for the LAN Server Management
     * panel. Both protections default to enabled (`true`) and are only changed
     * by explicit user confirmation on the phone.
     */
    fun panelSecurityConfig(): PcControlPanelSecurityConfig = synchronized(lock) {
        PcControlPanelSecurityConfig(
            requirePairing = preferences.getBoolean(KEY_REQUIRE_BROWSER_PAIRING, true),
            useHttps = preferences.getBoolean(KEY_USE_HTTPS, true),
        )
    }

    /**
     * Atomically updates whether LAN browsers must pair before accessing panel
     * routes, revokes all existing panel sessions, rotates the transport
     * generation id, and removes any open pairing window in one durable
     * `SharedPreferences.Editor.commit()`.
     *
     * Returns `true` only when the setting changed and the single durable
     * commit succeeded; returns `false` on no-op or persistence/sealing failure.
     */
    fun setRequireBrowserPairing(requirePairing: Boolean): Boolean = synchronized(lock) {
        val current = preferences.getBoolean(KEY_REQUIRE_BROWSER_PAIRING, true)
        if (current == requirePairing) return@synchronized false
        val (_, sealedTransportId) = prepareFreshSealedTransportIdLocked()
            ?: return@synchronized false
        val editor = preferences.edit()
            .putBoolean(KEY_REQUIRE_BROWSER_PAIRING, requirePairing)
        applySecurityInvalidationLocked(editor, sealedTransportId)
        commitSecurityTransitionLocked(editor)
    }

    /**
     * Atomically updates whether the LAN panel uses TLS 1.2/1.3 (`https://`) or
     * explicit unencrypted `http://`, clears stale listener TLS state when
     * switching to HTTP, revokes all existing panel sessions, rotates the
     * transport generation id, and removes any open pairing window in one
     * durable `SharedPreferences.Editor.commit()`.
     *
     * Returns `true` only when the setting changed and the single durable
     * commit succeeded; returns `false` on no-op or persistence/sealing failure.
     */
    fun setUseHttps(useHttps: Boolean): Boolean = synchronized(lock) {
        val current = preferences.getBoolean(KEY_USE_HTTPS, true)
        if (current == useHttps) return@synchronized false
        val (_, sealedTransportId) = prepareFreshSealedTransportIdLocked()
            ?: return@synchronized false
        val editor = preferences.edit()
            .putBoolean(KEY_USE_HTTPS, useHttps)
        if (!useHttps) {
            editor.putString(KEY_LISTENER_TLS_FINGERPRINT, "")
        }
        applySecurityInvalidationLocked(editor, sealedTransportId)
        commitSecurityTransitionLocked(editor, clearListenerTls = !useHttps)
    }

    /**
     * Atomically revokes all active panel sessions, rotates the transport
     * generation id, and closes any open pairing window in one durable commit.
     */
    fun revokePanelSessionsAndRotateTransport(): Boolean = synchronized(lock) {
        val sealedTransportId = prepareFreshSealedTransportIdLocked()?.second
        val editor = preferences.edit()
        applySecurityInvalidationLocked(editor, sealedTransportId)
        editor.commit()
    }

    private fun prepareFreshSealedTransportIdLocked(): Pair<String, SealedSecret>? {
        val existing = decryptText(KEY_TRANSPORT_ID)
        var fresh = PcControlCrypto.randomToken(java.security.SecureRandom(), 16)
        if (existing != null && fresh == existing) {
            fresh = PcControlCrypto.randomToken(java.security.SecureRandom(), 16)
        }
        val sealed = encrypt(fresh.toByteArray(Charsets.UTF_8)) ?: return null
        return fresh to sealed
    }

    private fun applySecurityInvalidationLocked(
        editor: SharedPreferences.Editor,
        sealedTransportId: SealedSecret?,
    ) {
        val existing = readPanelSessionsLocked()
        if (existing.isNotEmpty()) {
            val revoked = existing
                .map { it.copy(revoked = true) }
                .sortedByDescending { it.lastSeenAtEpochMs }
                .take(PcControlTransport.MAX_RETAINED_REVOKED_SESSIONS)
            editor.putString(KEY_PANEL_SESSIONS, serializePanelSessions(revoked))
        }
        if (sealedTransportId != null) {
            editor
                .putString(KEY_TRANSPORT_ID, sealedTransportId.value)
                .putString(KEY_TRANSPORT_ID_IV, sealedTransportId.iv)
        } else {
            editor
                .remove(KEY_TRANSPORT_ID)
                .remove(KEY_TRANSPORT_ID_IV)
        }
        removePairingWindowKeys(editor)
    }

    private fun commitSecurityTransitionLocked(
        editor: SharedPreferences.Editor,
        clearListenerTls: Boolean = false,
    ): Boolean {
        val keys = buildSet {
            add(KEY_REQUIRE_BROWSER_PAIRING)
            add(KEY_USE_HTTPS)
            add(KEY_PANEL_SESSIONS)
            add(KEY_TRANSPORT_ID)
            add(KEY_TRANSPORT_ID_IV)
            add(KEY_PAIRING_CODE)
            add(KEY_PAIRING_IV)
            add(KEY_PAIRING_EXPIRES)
            add(KEY_PAIRING_ATTEMPTS)
            add(KEY_PAIRING_ALLOW_MANAGE)
            if (clearListenerTls) add(KEY_LISTENER_TLS_FINGERPRINT)
        }
        val before = preferences.all
        val snapshot = keys.associateWith { key -> before[key] }
        if (editor.commit()) return true

        // Android updates SharedPreferences' in-memory map before commit() reports
        // a disk-write failure. Restore that map so the live listener/UI do not
        // adopt a security mode that was not durably confirmed.
        val restore = preferences.edit()
        snapshot.forEach { (key, value) ->
            when (value) {
                null -> restore.remove(key)
                is String -> restore.putString(key, value)
                is Boolean -> restore.putBoolean(key, value)
                is Int -> restore.putInt(key, value)
                is Long -> restore.putLong(key, value)
                is Float -> restore.putFloat(key, value)
                is Set<*> -> restore.putStringSet(key, value.filterIsInstance<String>().toMutableSet())
                else -> restore.remove(key)
            }
        }
        restore.commit()
        return false
    }

    private fun removePairingWindowKeys(editor: SharedPreferences.Editor) {
        editor
            .remove(KEY_PAIRING_CODE)
            .remove(KEY_PAIRING_IV)
            .remove(KEY_PAIRING_EXPIRES)
            .remove(KEY_PAIRING_ATTEMPTS)
            .remove(KEY_PAIRING_ALLOW_MANAGE)
    }

    // --------------------------------------------------------- panel sessions

    /**
     * Atomically validates the active pairing code, updates brute-force attempt
     * accounting, consumes the single-use code, and persists the hashed bearer
     * session in one synchronized store transaction so concurrent requests can
     * never redeem the same pairing code twice.
     */
    fun redeemPanelPairingCode(
        rawCode: String,
        rawClientName: String,
        tlsFingerprint: String,
        nowMs: Long,
        transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
    ): PanelPairOutcome = synchronized(lock) {
        val transaction = object : PanelPairingTransaction {
            override fun readWindow(): PanelPairingWindowState? {
                val expiresAt = preferences.getLong(KEY_PAIRING_EXPIRES, 0L)
                if (expiresAt <= 0L) return null
                val code = decryptText(KEY_PAIRING_CODE) ?: return null
                val attempts = preferences.getInt(KEY_PAIRING_ATTEMPTS, 0)
                return PanelPairingWindowState(
                    code = code,
                    expiresAtEpochMs = expiresAt,
                    attempts = attempts,
                )
            }

            override fun writeAttempts(attempts: Int) {
                preferences.edit().putInt(KEY_PAIRING_ATTEMPTS, attempts).commit()
            }

            override fun ensureTransportId(): String = transportId(createIfMissing = true)

            override fun commitPairedSessionAndConsumeWindow(session: PcControlPanelSession): Boolean {
                val currentTransportId = session.transportId
                val updatedSessions = mergePanelSessionLocked(
                    session = session,
                    currentTransportId = currentTransportId,
                    currentTlsFingerprint = session.tlsFingerprint.takeIf(PcControlTls::isValidFingerprint),
                    currentTransportScheme = session.transportScheme,
                )
                return preferences.edit()
                    .putString(KEY_PANEL_SESSIONS, serializePanelSessions(updatedSessions))
                    .remove(KEY_PAIRING_CODE)
                    .remove(KEY_PAIRING_IV)
                    .remove(KEY_PAIRING_EXPIRES)
                    .remove(KEY_PAIRING_ATTEMPTS)
                    .remove(KEY_PAIRING_ALLOW_MANAGE)
                    .commit()
            }
        }
        PcControlPanelSessionAuthenticator.redeemAtomically(
            rawCode = rawCode,
            rawClientName = rawClientName,
            tlsFingerprint = tlsFingerprint,
            nowMs = nowMs,
            transaction = transaction,
            transportScheme = transportScheme,
        )
    }

    fun activePanelSessions(nowMs: Long = System.currentTimeMillis()): List<PcControlPanelSession> =
        synchronized(lock) {
            val config = panelSecurityConfig()
            if (!config.requirePairing) return@synchronized emptyList()
            val currentTransportId = transportId(createIfMissing = false)
            val currentTls = if (config.useHttps) {
                preferences.getString(KEY_LAST_TLS_FINGERPRINT, "").orEmpty()
                    .takeIf(PcControlTls::isValidFingerprint)
            } else {
                null
            }
            readPanelSessionsLocked()
                .filter {
                    it.isActive(
                        currentTransportId = currentTransportId,
                        nowMs = nowMs,
                        currentTlsFingerprint = currentTls,
                        currentTransportScheme = config.transportScheme,
                    )
                }
                .sortedByDescending { it.lastSeenAtEpochMs }
        }

    fun savePanelSession(session: PcControlPanelSession): Boolean = synchronized(lock) {
        val currentTransportId = transportId(createIfMissing = false)
        val currentTls = session.tlsFingerprint.takeIf(PcControlTls::isValidFingerprint)
        writePanelSessionsLocked(
            mergePanelSessionLocked(session, currentTransportId, currentTls, session.transportScheme),
        )
        true
    }

    fun findPanelSessionByTokenHash(tokenHash: String): PcControlPanelSession? = synchronized(lock) {
        var matched: PcControlPanelSession? = null
        readPanelSessionsLocked().forEach { session ->
            if (PcControlCrypto.constantTimeEquals(session.tokenHash, tokenHash)) {
                matched = session
            }
        }
        matched
    }

    fun touchPanelSession(sessionId: String, nowMs: Long) = synchronized(lock) {
        val existing = readPanelSessionsLocked()
        val updated = existing.map { session ->
            if (session.sessionId == sessionId && nowMs - session.lastSeenAtEpochMs >= 15_000L) {
                session.copy(lastSeenAtEpochMs = nowMs)
            } else {
                session
            }
        }
        if (updated != existing) {
            writePanelSessionsLocked(updated)
        }
    }

    fun revokePanelSession(sessionId: String): Boolean = synchronized(lock) {
        val existing = readPanelSessionsLocked()
        var changed = false
        val updated = existing.map { session ->
            if (session.sessionId == sessionId && !session.revoked) {
                changed = true
                session.copy(revoked = true)
            } else {
                session
            }
        }
        if (changed) {
            writePanelSessionsLocked(updated)
        }
        changed
    }

    fun revokeAllPanelSessions() = synchronized(lock) {
        revokeAllPanelSessionsLocked()
    }

    private fun revokeAllPanelSessionsLocked() {
        val existing = readPanelSessionsLocked()
        if (existing.isEmpty()) return
        val revoked = existing
            .map { it.copy(revoked = true) }
            .sortedByDescending { it.lastSeenAtEpochMs }
            .take(PcControlTransport.MAX_RETAINED_REVOKED_SESSIONS)
        writePanelSessionsLocked(revoked)
    }

    private fun mergePanelSessionLocked(
        session: PcControlPanelSession,
        currentTransportId: String,
        currentTlsFingerprint: String?,
        currentTransportScheme: String,
    ): List<PcControlPanelSession> {
        val existing = readPanelSessionsLocked().filterNot { it.sessionId == session.sessionId }
        val active = existing
            .filter {
                it.isActive(
                    currentTransportId = currentTransportId,
                    nowMs = session.createdAtEpochMs,
                    currentTlsFingerprint = currentTlsFingerprint,
                    currentTransportScheme = currentTransportScheme,
                )
            }
            .sortedByDescending { it.lastSeenAtEpochMs }
            .take((PcControlTransport.MAX_PANEL_SESSIONS - 1).coerceAtLeast(0))
        val inactive = existing
            .filterNot {
                it.isActive(
                    currentTransportId = currentTransportId,
                    nowMs = session.createdAtEpochMs,
                    currentTlsFingerprint = currentTlsFingerprint,
                    currentTransportScheme = currentTransportScheme,
                )
            }
            .sortedByDescending { it.lastSeenAtEpochMs }
            .take(PcControlTransport.MAX_RETAINED_REVOKED_SESSIONS)
        return active + session + inactive
    }

    private fun readPanelSessionsLocked(): List<PcControlPanelSession> {
        val raw = preferences.getString(KEY_PANEL_SESSIONS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index) ?: continue
                    val sessionId = obj.optString("sessionId")
                    val tokenHash = obj.optString("tokenHash")
                    val transportId = obj.optString("transportId")
                    if (sessionId.isBlank() || tokenHash.isBlank() || transportId.isBlank()) continue
                    val scheme = if (obj.optString("transportScheme") == PcControlPanelSecurityConfig.SCHEME_HTTP) {
                        PcControlPanelSecurityConfig.SCHEME_HTTP
                    } else {
                        PcControlPanelSecurityConfig.SCHEME_HTTPS
                    }
                    add(
                        PcControlPanelSession(
                            sessionId = sessionId,
                            tokenHash = tokenHash,
                            clientName = obj.optString("clientName").ifBlank { "LAN browser" },
                            transportId = transportId,
                            tlsFingerprint = obj.optString("tlsFingerprint").orEmpty(),
                            transportScheme = scheme,
                            createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
                            expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                            lastSeenAtEpochMs = obj.optLong("lastSeenAtEpochMs", 0L),
                            revoked = obj.optBoolean("revoked", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializePanelSessions(sessions: List<PcControlPanelSession>): String {
        val array = JSONArray()
        sessions.forEach { session ->
            array.put(
                JSONObject()
                    .put("sessionId", session.sessionId)
                    .put("tokenHash", session.tokenHash)
                    .put("clientName", session.clientName)
                    .put("transportId", session.transportId)
                    .put("tlsFingerprint", session.tlsFingerprint)
                    .put("transportScheme", session.transportScheme)
                    .put("createdAtEpochMs", session.createdAtEpochMs)
                    .put("expiresAtEpochMs", session.expiresAtEpochMs)
                    .put("lastSeenAtEpochMs", session.lastSeenAtEpochMs)
                    .put("revoked", session.revoked),
            )
        }
        return array.toString()
    }

    private fun writePanelSessionsLocked(sessions: List<PcControlPanelSession>) {
        preferences.edit().putString(KEY_PANEL_SESSIONS, serializePanelSessions(sessions)).commit()
    }

    // ------------------------------------------------------------------ audit

    fun audit(event: PcControlAuditEvent) = synchronized(lock) {
        val cleanType = PcControlRedaction.message(event.type, 40).replace('|', '/')
        val cleanOutcome = PcControlRedaction.message(event.outcome, 24).replace('|', '/')
        val cleanSubject = PcControlRedaction.message(event.subject, 96).replace('|', '/')
        val entry = listOf(
            event.atEpochMs.toString(),
            cleanType,
            cleanOutcome,
            cleanSubject,
        ).joinToString("|")
        val existing = preferences.getString(KEY_AUDIT, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
        val retained = (existing + entry).takeLast(MAX_AUDIT_ENTRIES)
        preferences.edit().putString(KEY_AUDIT, retained.joinToString("\n")).apply()
    }

    fun recentAudit(limit: Int = 20): List<PcControlAuditEvent> = synchronized(lock) {
        preferences.getString(KEY_AUDIT, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 4) return@mapNotNull null
                val at = parts[0].toLongOrNull() ?: return@mapNotNull null
                PcControlAuditEvent(parts[1], parts[2], parts[3], "", at)
            }
            .takeLast(limit)
            .reversed()
    }

    fun clearAudit() = synchronized(lock) {
        preferences.edit().putString(KEY_AUDIT, "").commit()
    }

    // --------------------------------------------------------------- listener

    data class ListenerSnapshot(
        val state: String,
        val address: String,
        val reason: String,
        val updatedAtEpochMs: Long,
        val tlsFingerprint: String = "",
        val transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
    )

    fun setListenerState(
        state: String,
        address: String,
        reason: String,
        nowMs: Long,
        tlsFingerprint: String = "",
        transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
    ) = synchronized(lock) {
        val scheme = if (transportScheme == PcControlPanelSecurityConfig.SCHEME_HTTP) {
            PcControlPanelSecurityConfig.SCHEME_HTTP
        } else {
            PcControlPanelSecurityConfig.SCHEME_HTTPS
        }
        val validFp = if (scheme == PcControlPanelSecurityConfig.SCHEME_HTTPS) {
            tlsFingerprint.takeIf(PcControlTls::isValidFingerprint).orEmpty()
        } else {
            ""
        }
        val editor = preferences.edit()
        writeListenerStateLocked(editor, state, address, reason, nowMs, validFp, scheme)
        editor.commit()
    }

    /**
     * Records the extension's reported listener state and atomically revokes
     * existing panel sessions whenever a new valid TLS certificate identity
     * replaces a previous one or the transport scheme changes.
     *
     * Returns true if a transport identity or scheme change was detected and
     * committed atomically with session/pairing invalidation.
     */
    fun updateListenerStateAndDetectTlsChange(
        state: String,
        address: String,
        reason: String,
        tlsFingerprint: String,
        nowMs: Long,
        transportScheme: String = PcControlPanelSecurityConfig.SCHEME_HTTPS,
    ): Boolean = synchronized(lock) {
        val scheme = if (transportScheme == PcControlPanelSecurityConfig.SCHEME_HTTP) {
            PcControlPanelSecurityConfig.SCHEME_HTTP
        } else {
            PcControlPanelSecurityConfig.SCHEME_HTTPS
        }
        val validFp = if (scheme == PcControlPanelSecurityConfig.SCHEME_HTTPS) {
            tlsFingerprint.takeIf(PcControlTls::isValidFingerprint).orEmpty()
        } else {
            ""
        }
        var identityChanged = false
        val previousScheme = preferences.getString(
            KEY_LISTENER_TRANSPORT_SCHEME,
            PcControlPanelSecurityConfig.SCHEME_HTTPS,
        ).orEmpty()
        if (state == "listening" && previousScheme.isNotEmpty() && previousScheme != scheme) {
            val hasMismatchedSchemeSession = readPanelSessionsLocked().any { !it.revoked && it.transportScheme != scheme }
            if (hasMismatchedSchemeSession) {
                identityChanged = true
            }
        }
        if (validFp.isNotEmpty()) {
            val previousFp = preferences.getString(KEY_LAST_TLS_FINGERPRINT, "").orEmpty()
            val hasMismatchedSession = readPanelSessionsLocked().any { session ->
                !session.revoked &&
                    (
                        session.transportScheme != PcControlPanelSecurityConfig.SCHEME_HTTPS ||
                            (
                                PcControlTls.isValidFingerprint(session.tlsFingerprint) &&
                                    !PcControlCrypto.constantTimeEquals(session.tlsFingerprint, validFp)
                                )
                        )
            }
            val fingerprintChanged = PcControlTls.isValidFingerprint(previousFp) &&
                !PcControlCrypto.constantTimeEquals(previousFp, validFp)
            if (fingerprintChanged || hasMismatchedSession) {
                identityChanged = true
            }
        }
        val editor = preferences.edit()
        writeListenerStateLocked(editor, state, address, reason, nowMs, validFp, scheme)
        if (identityChanged) {
            applySecurityInvalidationLocked(editor, prepareFreshSealedTransportIdLocked()?.second)
        }
        val committed = editor.commit()
        identityChanged && committed
    }

    private fun writeListenerStateLocked(
        editor: SharedPreferences.Editor,
        state: String,
        address: String,
        reason: String,
        nowMs: Long,
        validFp: String,
        scheme: String,
    ) {
        editor
            .putString(KEY_LISTENER_STATE, state.take(32))
            .putString(KEY_LISTENER_ADDRESS, address.filter { it.isLetterOrDigit() || it in ".:[]-_" }.take(64))
            .putString(KEY_LISTENER_REASON, reason.take(96))
            .putString(KEY_LISTENER_TRANSPORT_SCHEME, scheme)
            .putString(KEY_LISTENER_TLS_FINGERPRINT, if (state == "listening") validFp else "")
            .putLong(KEY_LISTENER_UPDATED, nowMs)
        if (validFp.isNotEmpty()) {
            editor.putString(KEY_LAST_TLS_FINGERPRINT, validFp)
        }
    }

    fun listenerState(): ListenerSnapshot = synchronized(lock) {
        val scheme = if (preferences.getString(KEY_LISTENER_TRANSPORT_SCHEME, null) == PcControlPanelSecurityConfig.SCHEME_HTTP) {
            PcControlPanelSecurityConfig.SCHEME_HTTP
        } else {
            PcControlPanelSecurityConfig.SCHEME_HTTPS
        }
        ListenerSnapshot(
            state = preferences.getString(KEY_LISTENER_STATE, "stopped").orEmpty(),
            address = preferences.getString(KEY_LISTENER_ADDRESS, "").orEmpty(),
            reason = preferences.getString(KEY_LISTENER_REASON, "").orEmpty(),
            updatedAtEpochMs = preferences.getLong(KEY_LISTENER_UPDATED, 0L),
            tlsFingerprint = if (scheme == PcControlPanelSecurityConfig.SCHEME_HTTPS) {
                preferences.getString(KEY_LISTENER_TLS_FINGERPRINT, "").orEmpty()
            } else {
                ""
            },
            transportScheme = scheme,
        )
    }

    fun lastTlsFingerprint(): String = synchronized(lock) {
        preferences.getString(KEY_LAST_TLS_FINGERPRINT, "").orEmpty()
    }

    // ----------------------------------------------------------------- crypto

    private fun secretKeyOf(clientId: String) = "$PREFIX_SECRET$clientId"

    private fun ivKeyOf(clientId: String) = "$PREFIX_IV$clientId"

    private fun encrypt(plaintext: ByteArray): SealedSecret? = sealer.encrypt(plaintext)

    private fun decrypt(valueKey: String, ivKey: String): ByteArray? {
        val sealedValue = preferences.getString(valueKey, null) ?: return null
        val iv = preferences.getString(ivKey, null) ?: return null
        return sealer.decrypt(sealedValue, iv)
    }

    private fun decryptText(valueKey: String): String? {
        val encrypted = preferences.getString(valueKey, null) ?: return null
        val iv = preferences.getString("${valueKey}_iv", null) ?: return null
        return sealer.decrypt(encrypted, iv)?.toString(Charsets.UTF_8)
    }

    private fun defaultPairingCapabilitiesLocked(): Set<String> =
        if (preferences.getBoolean(KEY_PAIRING_ALLOW_MANAGE, true)) {
            PcControlTransportCapability.ALL.toSet()
        } else {
            setOf(PcControlTransportCapability.READ_ONLY_STATUS)
        }

    private fun parseCapabilities(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return setOf(PcControlTransportCapability.READ_ONLY_STATUS)
        val parsed = raw.split(',')
            .map(String::trim)
            .filter { it in PcControlTransportCapability.ALL }
            .toSet()
        return parsed + PcControlTransportCapability.READ_ONLY_STATUS
    }

    private fun sanitizeName(name: String): String =
        name.filter { !it.isISOControl() }.trim().take(PcControlTransport.MAX_CLIENT_NAME_CHARS)
            .ifBlank { "PC" }

    private companion object {
        const val PREFERENCES = "pc_control_transport"
        const val PREFIX_NAME = "name."
        const val PREFIX_SECRET = "secret."
        const val PREFIX_IV = "iv."
        const val PREFIX_CAPS = "caps."
        const val PREFIX_CREATED = "created."
        const val PREFIX_SEEN = "seen."
        const val KEY_TRANSPORT_ID = "transport_id"
        const val KEY_TRANSPORT_ID_IV = "transport_id_iv"
        const val KEY_PAIRING_CODE = "pairing_code"
        const val KEY_PAIRING_IV = "pairing_code_iv"
        const val KEY_PAIRING_EXPIRES = "pairing_expires"
        const val KEY_PAIRING_ATTEMPTS = "pairing_attempts"
        const val KEY_PAIRING_ALLOW_MANAGE = "pairing_allow_manage"
        const val KEY_PANEL_SESSIONS = "panel_sessions"
        const val KEY_REQUIRE_BROWSER_PAIRING = "panel_require_browser_pairing"
        const val KEY_USE_HTTPS = "panel_use_https"
        const val KEY_AUDIT = "audit"
        const val KEY_LISTENER_STATE = "listener_state"
        const val KEY_LISTENER_ADDRESS = "listener_address"
        const val KEY_LISTENER_REASON = "listener_reason"
        const val KEY_LISTENER_UPDATED = "listener_updated"
        const val KEY_LISTENER_TRANSPORT_SCHEME = "listener_transport_scheme"
        const val KEY_LISTENER_TLS_FINGERPRINT = "listener_tls_fingerprint"
        const val KEY_LAST_TLS_FINGERPRINT = "last_tls_fingerprint"
        const val MAX_AUDIT_ENTRIES = 200
    }
}

private class AndroidKeyStoreSecretSealer(
    private val keyAlias: String,
) : SecretSealer {
    override fun encrypt(plaintext: ByteArray): SealedSecret? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        SealedSecret(
            value = Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP),
            iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
        )
    }.getOrNull()

    override fun decrypt(value: String, iv: String): ByteArray? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
        )
        cipher.doFinal(Base64.decode(value, Base64.NO_WRAP))
    }.getOrNull()

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
