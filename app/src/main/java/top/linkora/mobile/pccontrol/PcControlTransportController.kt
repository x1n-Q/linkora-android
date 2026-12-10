package top.linkora.mobile.pccontrol

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import top.linkora.mobile.auth.DeviceAuthorization
import top.linkora.mobile.auth.DeviceTokenResult
import top.linkora.mobile.auth.LinkoraApi
import top.linkora.mobile.auth.LinkoraApiException
import top.linkora.mobile.auth.TokenStore
import top.linkora.mobile.connector.TunnelConnectorService
import top.linkora.mobile.mariadb.MariaDbRuntimeStatus
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceChanges
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.pccontrol.contract.transport.PanelAuthHeader
import top.linkora.pccontrol.contract.transport.PanelPairOutcome
import top.linkora.pccontrol.contract.transport.PanelSessionValidation
import top.linkora.pccontrol.contract.transport.PcControlAuditEvent
import top.linkora.pccontrol.contract.transport.PcControlAuditOutcomes
import top.linkora.pccontrol.contract.transport.PcControlAuditTypes
import top.linkora.pccontrol.contract.transport.PcControlCrypto
import top.linkora.pccontrol.contract.transport.PcControlHttpRequest
import top.linkora.pccontrol.contract.transport.PcControlHttpResponse
import top.linkora.pccontrol.contract.transport.PcControlEndpoints
import top.linkora.pccontrol.contract.transport.PcControlJson
import top.linkora.pccontrol.contract.transport.PcControlManagement
import top.linkora.pccontrol.contract.transport.PcControlPanelSecurityConfig
import top.linkora.pccontrol.contract.transport.PcControlPanelSession
import top.linkora.pccontrol.contract.transport.PcControlPanelSessionAuthenticator
import top.linkora.pccontrol.contract.transport.PcControlPaths
import top.linkora.pccontrol.contract.transport.PcControlRelay
import top.linkora.pccontrol.contract.transport.PcControlRedaction
import top.linkora.pccontrol.contract.transport.PcControlReplayGuard
import top.linkora.pccontrol.contract.transport.PcControlRequestAuth
import top.linkora.pccontrol.contract.transport.PcControlTls
import top.linkora.pccontrol.contract.transport.PcControlTransportCapability
import top.linkora.pccontrol.contract.transport.PcControlTransportEngine
import top.linkora.pccontrol.contract.transport.PcControlTransportServices

/**
 * Main-app authority for the local-only transport.
 *
 * The headless extension owns the socket; this controller decides whether a
 * request is allowed, which client it belongs to, what the read-only payload is
 * and what goes into the audit trail. All secrets stay in this process.
 */
class PcControlTransportController(context: Context) {
    private val appContext = context.applicationContext
    private val sessionStore = PcControlSessionStore(appContext)
    private val store = PcControlTransportStore(appContext)
    private val source = PcControlReadOnlySource(appContext, store, sessionStore)
    private val linkoraApi = LinkoraApi()
    private val tokenStore = TokenStore(appContext)
    private val databaseBrowser = PcControlDatabaseBrowser(appContext)
    private val databaseImporter = PcControlDatabaseImporter(appContext)
    private val sqliteHandler = PcControlSqliteHandler(appContext)
    private val v2RuntimeBridge = PcControlV2RuntimeBridge(appContext)
    @Volatile private var panelAuthorization: PanelAuthorization? = null
    private val management =
        PcControlManagementDispatcher(AndroidPcControlRuntimeControl(appContext))
    private val engine = PcControlTransportEngine(
        services = object : PcControlTransportServices {
            override fun sessionBinding(nowMs: Long): PcControlRequestAuth.SessionBinding {
                val snapshot = sessionStore.snapshot()
                return PcControlRequestAuth.SessionBinding(
                    sessionId = store.transportId(createIfMissing = false),
                    enabled = snapshot.enabled && snapshot.session != null,
                    expiresAtEpochMs = snapshot.session?.expiresAtEpochMs ?: 0L,
                )
            }

            override fun activePairingCode(nowMs: Long): String? = store.activePairingCode(nowMs)

            override fun notePairingAttempt(succeeded: Boolean, nowMs: Long): Boolean =
                store.notePairingAttempt(nowMs)

            override fun clientSecret(clientId: String): ByteArray? = store.secret(clientId)

            override fun clientCapabilities(clientId: String): Set<String> =
                store.clientCapabilities(clientId)

            override fun savePairedClient(
                clientId: String,
                clientName: String,
                secret: ByteArray,
                nowMs: Long,
            ): Boolean {
                val saved = store.saveClient(clientId, clientName, secret, nowMs)
                if (saved) store.markSeen(clientId, nowMs)
                return saved
            }

            override fun markClientSeen(clientId: String, nowMs: Long) {
                store.markSeen(clientId, nowMs)
            }

            override fun closePairingWindow() {
                store.closePairingWindow()
            }

            override fun snapshot(nowMs: Long) = source.snapshot(nowMs)

            override fun manage(commandId: String, nowMs: Long) =
                management.manage(commandId)

            override fun audit(event: PcControlAuditEvent) = store.audit(event)

            override fun nowMs(): Long = System.currentTimeMillis()
        },
        replayGuard = PcControlReplayGuard(),
    )

    // --------------------------------------------------------------- transport

    /** Handles one relayed request and answers with a relay response envelope. */
    fun handleRelay(payload: String): String {
        val relay = try {
            top.linkora.pccontrol.contract.transport.PcControlRelay.decodeRequest(payload)
        } catch (_: Exception) {
            return top.linkora.pccontrol.contract.transport.PcControlRelay.encodeResponse(
                400,
                errorEnvelope("transport_malformed"),
            )
        }
        if (!sessionEnabled()) {
            store.audit(
                event(PcControlAuditTypes.REJECTED, PcControlAuditOutcomes.DENIED, "transport_disabled"),
            )
            return top.linkora.pccontrol.contract.transport.PcControlRelay.encodeResponse(
                403,
                errorEnvelope("transport_disabled"),
            )
        }
        val query = buildMap {
            relay.limit?.let { put("limit", it) }
            relay.source?.let { put("source", it) }
        }
        val request = PcControlHttpRequest(
            method = relay.method,
            path = relay.path,
            query = query,
            headers = if (relay.envelope.isEmpty()) emptyMap() else mapOf(
                PcControlTransportEngine.HEADER_REQUEST to relay.envelope,
            ),
            body = relay.body,
            remoteAddress = relay.remoteLabel,
        )
        val response = engine.handle(request)
        return top.linkora.pccontrol.contract.transport.PcControlRelay.encodeResponse(
            response.status,
            String(response.body, Charsets.UTF_8),
        )
    }

    /**
     * Handles the dashboard hosted by the signed Android extension.
     *
     * Security layers:
     * 1. Binder IPC authenticates the signed Linkora extension package.
     * 2. Phone-side Server Management must be enabled ([sessionEnabled]).
     * 3. Transport encryption: HTTPS/TLS 1.2/1.3 is enabled by default and
     *    strictly enforced (`403 panel_tls_required` on plain HTTP). Plain HTTP
     *    is accepted ONLY when the user explicitly disabled `Use HTTPS` on the
     *    phone, and never after a silent downgrade.
     * 4. Browser pairing: enabled by default; when enabled, every non-auth
     *    route requires a valid, unexpired, non-revoked bearer session bound to
     *    the current transport generation, scheme, and (under HTTPS) TLS
     *    fingerprint. When explicitly disabled on the phone, per-route
     *    write/import/restore confirmations, path scoping, and Binder/enable
     *    checks still apply.
     */
    fun handlePanel(payload: String): String = handlePanel(payload, System.currentTimeMillis())

    internal fun handlePanel(payload: String, nowMs: Long): String {
        val relay = try {
            PcControlRelay.decodeRequest(payload)
        } catch (_: Exception) {
            return panelResponse(400, panelError("panel_malformed", "The panel request was malformed."))
        }
        if (!sessionEnabled()) {
            return panelResponse(403, panelError("panel_disabled", "Server Management is disabled on the phone."))
        }
        val config = store.panelSecurityConfig()
        val relayAuth = PanelAuthHeader.decodeRelayAuth(relay.envelope)
        val activeTlsFingerprint: String
        if (config.useHttps) {
            val tlsFingerprint = relayAuth.tlsFingerprint
            if (relayAuth.transportScheme != PcControlPanelSecurityConfig.SCHEME_HTTPS || tlsFingerprint == null) {
                store.audit(
                    event(
                        PcControlAuditTypes.REJECTED,
                        PcControlAuditOutcomes.DENIED,
                        "panel_tls_required:${relay.path}",
                    ),
                )
                return panelResponse(
                    403,
                    panelError(
                        "panel_tls_required",
                        "Encrypted HTTPS transport is required while Use HTTPS is enabled on the phone.",
                    ),
                )
            }
            val activeListener = store.listenerState()
            if (activeListener.state == "listening" &&
                activeListener.transportScheme == PcControlPanelSecurityConfig.SCHEME_HTTPS &&
                PcControlTls.isValidFingerprint(activeListener.tlsFingerprint) &&
                !PcControlCrypto.constantTimeEquals(activeListener.tlsFingerprint, tlsFingerprint)
            ) {
                store.audit(
                    event(
                        PcControlAuditTypes.REJECTED,
                        PcControlAuditOutcomes.DENIED,
                        "panel_tls_mismatch:${relay.path}",
                    ),
                )
                return panelResponse(
                    403,
                    panelError(
                        "panel_tls_mismatch",
                        "This request did not match the phone's active HTTPS certificate identity.",
                    ),
                )
            }
            activeTlsFingerprint = tlsFingerprint
        } else {
            if (relayAuth.transportScheme != PcControlPanelSecurityConfig.SCHEME_HTTP) {
                store.audit(
                    event(
                        PcControlAuditTypes.REJECTED,
                        PcControlAuditOutcomes.DENIED,
                        "panel_transport_mismatch:${relay.path}",
                    ),
                )
                return panelResponse(
                    403,
                    panelError(
                        "panel_transport_mode_mismatch",
                        "Server Management is configured for plain HTTP on the phone. Reconnect using http://.",
                    ),
                )
            }
            activeTlsFingerprint = ""
        }

        val rawToken = relayAuth.sessionToken
        if (relay.path == PcControlPaths.PANEL_AUTH_STATUS && relay.method == "GET") {
            return handlePanelAuthStatus(rawToken, activeTlsFingerprint, config, nowMs)
        }
        if (relay.path == PcControlPaths.PANEL_AUTH_PAIR && relay.method == "POST") {
            return handlePanelAuthPair(relay.body, activeTlsFingerprint, config, nowMs)
        }
        if (relay.path == PcControlPaths.PANEL_AUTH_LOGOUT && relay.method == "POST") {
            return handlePanelAuthLogout(rawToken, activeTlsFingerprint, config, nowMs)
        }
        if (relay.path in setOf(
                PcControlPaths.PANEL_AUTH_STATUS,
                PcControlPaths.PANEL_AUTH_PAIR,
                PcControlPaths.PANEL_AUTH_LOGOUT,
            )
        ) {
            return panelResponse(405, panelError("panel_method", "This method is not allowed."))
        }

        if (config.requirePairing) {
            val validation = authenticatePanelToken(rawToken, activeTlsFingerprint, config.transportScheme, nowMs)
            if (validation !is PanelSessionValidation.Valid) {
                store.audit(
                    event(
                        PcControlAuditTypes.REJECTED,
                        PcControlAuditOutcomes.DENIED,
                        "panel_auth:${validation.errorCode}:${relay.path}",
                    ),
                )
                return panelResponse(401, panelError(validation.errorCode, validation.errorMessage))
            }
        }

        val now = nowMs
        val query = buildMap {
            relay.limit?.let { put("limit", it) }
            relay.source?.let { put("source", it) }
        }
        return when {
            relay.path == PcControlPaths.PANEL_PROJECT_FILE && relay.method == "POST" ->
                handlePanelFileUpload(relay.body, now)
            relay.path == PcControlPaths.PANEL_PROJECT_ACTIVATE && relay.method == "POST" ->
                handlePanelProjectActivation(relay.body, now)
            relay.path == PcControlPaths.PANEL_PROJECT_RENAME && relay.method == "POST" ->
                handlePanelProjectRename(relay.body, now)
            relay.path == PcControlPaths.PANEL_DATABASE_TABLES && relay.method == "GET" ->
                handlePanelDatabase { databaseBrowser.tables() }
            relay.path == PcControlPaths.PANEL_DATABASE_TABLE && relay.method == "POST" ->
                handlePanelDatabase {
                    databaseBrowser.table(JSONObject(relay.body).optString("table"))
                }
            relay.path == PcControlPaths.PANEL_DATABASE_IMPORT && relay.method == "POST" ->
                handlePanelDatabaseImport(relay.body, now)
            relay.path in PANEL_SQLITE_ROUTES && relay.method == "POST" ->
                handlePanelSqlite(relay.path, relay.body)
            relay.path == PcControlPaths.PANEL_V2_RUNTIME_ACTION && relay.method == "POST" -> {
                val result = v2RuntimeBridge.handleAction(relay.body)
                store.audit(
                    event(
                        PcControlAuditTypes.COMMAND,
                        if (result.ok) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
                        result.auditSubject,
                    ),
                )
                panelResponse(result.statusCode, result.jsonBody)
            }
            relay.path == PcControlPaths.PANEL_VALKEY_ACTION && relay.method == "POST" -> {
                val result = PcControlValkeyHandler(appContext).handleAction(relay.body)
                store.audit(
                    event(
                        PcControlAuditTypes.COMMAND,
                        if (result.ok) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
                        result.auditSubject,
                    ),
                )
                panelResponse(result.statusCode, result.jsonBody)
            }
            relay.path == PcControlPaths.PANEL_NGINX_ACTION && relay.method == "POST" -> {
                val result = PcControlNginxHandler(appContext).handleAction(relay.body)
                store.audit(
                    event(
                        PcControlAuditTypes.COMMAND,
                        if (result.ok) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
                        result.auditSubject,
                    ),
                )
                panelResponse(result.statusCode, result.jsonBody)
            }
            relay.path == PcControlPaths.PANEL_MODULAR_ACTION && relay.method == "POST" -> {
                val result = PcControlModularHandler(appContext).handleAction(relay.body)
                store.audit(
                    event(
                        PcControlAuditTypes.COMMAND,
                        if (result.ok) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
                        result.auditSubject,
                    ),
                )
                panelResponse(result.statusCode, result.jsonBody)
            }
            relay.path == PcControlPaths.PANEL_SNAPSHOT && relay.method == "GET" -> {
                val body = runCatching {
                    PcControlEndpoints.renderPanelSnapshot(source.snapshot(now))
                }.getOrElse {
                    return panelResponse(
                        500,
                        panelError("panel_internal", "The phone could not build the dashboard snapshot."),
                    )
                }
                panelResponse(200, body)
            }
            relay.path == PcControlPaths.PANEL_ACCOUNT && relay.method == "GET" ->
                handlePanelAccount()
            relay.path == PcControlPaths.PANEL_ACCOUNT_DEVICE_START && relay.method == "POST" ->
                handlePanelDeviceStart()
            relay.path == PcControlPaths.PANEL_ACCOUNT_DEVICE_POLL && relay.method == "POST" ->
                handlePanelDevicePoll()
            relay.path == PcControlPaths.PANEL_ACCOUNT_SIGN_OUT && relay.method == "POST" ->
                handlePanelSignOut()
            relay.path == PcControlPaths.PANEL_PUBLISH_CLAIM && relay.method == "POST" ->
                handlePanelPublishClaim(relay.body, now)
            relay.path == PcControlPaths.PANEL_PUBLISH_CONNECT && relay.method == "POST" ->
                handlePanelPublishConnect(relay.body, now)
            relay.path == PcControlPaths.PANEL_PUBLISH_STOP && relay.method == "POST" ->
                handlePanelPublishStop(now)
            PcControlPaths.isReadOnly(relay.path) && relay.method == "GET" -> {
                val body = runCatching {
                    PcControlEndpoints.render(
                        path = relay.path,
                        query = query,
                        snapshot = source.snapshot(now),
                        capabilities = PcControlTransportCapability.ALL.toSet(),
                    )
                }.getOrElse {
                    return panelResponse(500, panelError("panel_internal", "The phone could not build this view."))
                }
                panelResponse(200, body)
            }
            PcControlPaths.isManagement(relay.path) && relay.method == "POST" -> {
                val command = PcControlManagement.forPath(relay.path)
                    ?: return panelResponse(404, panelError("panel_not_found", "Unknown action."))
                val outcome = management.manage(command.id)
                store.audit(
                    event(
                        PcControlAuditTypes.COMMAND,
                        if (outcome.accepted) PcControlAuditOutcomes.OK else PcControlAuditOutcomes.ERROR,
                        command.id,
                    ),
                )
                panelResponse(
                    if (outcome.accepted) 200 else 409,
                    PcControlManagement.render(command, outcome, now),
                )
            }
            PcControlPaths.isReadOnly(relay.path) || PcControlPaths.isManagement(relay.path) ->
                panelResponse(405, panelError("panel_method", "This method is not allowed."))
            relay.path in PcControlPaths.PANEL_ALL ->
                panelResponse(405, panelError("panel_method", "This method is not allowed."))
            else -> panelResponse(404, panelError("panel_not_found", "This panel route does not exist."))
        }
    }

    private fun authenticatePanelToken(
        rawToken: String?,
        tlsFingerprint: String,
        transportScheme: String,
        nowMs: Long,
    ): PanelSessionValidation =
        PcControlPanelSessionAuthenticator.authenticate(
            rawToken = rawToken,
            currentTransportId = store.transportId(createIfMissing = false),
            currentTlsFingerprint = tlsFingerprint,
            lookupByHash = store::findPanelSessionByTokenHash,
            nowMs = nowMs,
            currentTransportScheme = transportScheme,
            touchSession = store::touchPanelSession,
        )

    private fun handlePanelAuthStatus(
        rawToken: String?,
        tlsFingerprint: String,
        config: PcControlPanelSecurityConfig,
        nowMs: Long,
    ): String {
        val formattedFingerprint = if (config.useHttps) PcControlTls.formatFingerprint(tlsFingerprint) else ""
        val warningsJson = PcControlJson.array(config.activeWarnings().map(PcControlJson::string))
        if (!config.requirePairing) {
            return panelResponse(
                200,
                PcControlJson.obj(
                    "authenticated" to PcControlJson.bool(true),
                    "pairingRequired" to PcControlJson.bool(false),
                    "pairingOpen" to PcControlJson.bool(false),
                    "httpsEnabled" to PcControlJson.bool(config.useHttps),
                    "tlsRequired" to PcControlJson.bool(config.useHttps),
                    "transportScheme" to PcControlJson.string(config.transportScheme),
                    "tlsFingerprint" to PcControlJson.string(formattedFingerprint),
                    "warnings" to warningsJson,
                ),
            )
        }
        val pairingOpen = store.activePairingCode(nowMs) != null
        return when (val validation = authenticatePanelToken(rawToken, tlsFingerprint, config.transportScheme, nowMs)) {
            is PanelSessionValidation.Valid -> panelResponse(
                200,
                PcControlJson.obj(
                    "authenticated" to PcControlJson.bool(true),
                    "pairingRequired" to PcControlJson.bool(true),
                    "pairingOpen" to PcControlJson.bool(pairingOpen),
                    "httpsEnabled" to PcControlJson.bool(config.useHttps),
                    "tlsRequired" to PcControlJson.bool(config.useHttps),
                    "transportScheme" to PcControlJson.string(config.transportScheme),
                    "tlsFingerprint" to PcControlJson.string(formattedFingerprint),
                    "warnings" to warningsJson,
                    "sessionId" to PcControlJson.string(validation.session.sessionId),
                    "clientName" to PcControlJson.string(validation.session.clientName),
                    "expiresAtEpochMs" to PcControlJson.num(validation.session.expiresAtEpochMs),
                ),
            )
            else -> {
                val fields = mutableListOf(
                    "authenticated" to PcControlJson.bool(false),
                    "pairingRequired" to PcControlJson.bool(true),
                    "pairingOpen" to PcControlJson.bool(pairingOpen),
                    "httpsEnabled" to PcControlJson.bool(config.useHttps),
                    "tlsRequired" to PcControlJson.bool(config.useHttps),
                    "transportScheme" to PcControlJson.string(config.transportScheme),
                    "tlsFingerprint" to PcControlJson.string(formattedFingerprint),
                    "warnings" to warningsJson,
                )
                if (validation !is PanelSessionValidation.Missing) {
                    fields.add("error" to PcControlJson.string(validation.errorCode))
                    fields.add("message" to PcControlJson.string(validation.errorMessage))
                }
                panelResponse(200, PcControlJson.obj(*fields.toTypedArray()))
            }
        }
    }

    private fun handlePanelAuthPair(
        body: String,
        tlsFingerprint: String,
        config: PcControlPanelSecurityConfig,
        nowMs: Long,
    ): String {
        if (!config.requirePairing) {
            return panelResponse(
                409,
                panelError(
                    "panel_pairing_disabled",
                    "Browser pairing is currently disabled on the phone.",
                ),
            )
        }
        val json = runCatching { JSONObject(body) }.getOrElse {
            return panelResponse(400, panelError("panel_malformed", "Pairing request body must be JSON."))
        }
        val code = json.optString("code")
        val clientName = json.optString("clientName")
        val outcome = store.redeemPanelPairingCode(
            rawCode = code,
            rawClientName = clientName,
            tlsFingerprint = if (config.useHttps) tlsFingerprint else "",
            nowMs = nowMs,
            transportScheme = config.transportScheme,
        )
        return when (outcome) {
            is PanelPairOutcome.Paired -> {
                store.audit(
                    event(
                        PcControlAuditTypes.PAIRING_SUCCEEDED,
                        PcControlAuditOutcomes.OK,
                        "panel:${outcome.session.clientName}:${config.transportScheme}",
                    ),
                )
                panelResponse(
                    200,
                    PcControlJson.obj(
                        "authenticated" to PcControlJson.bool(true),
                        "sessionToken" to PcControlJson.string(outcome.sessionToken),
                        "sessionId" to PcControlJson.string(outcome.session.sessionId),
                        "clientName" to PcControlJson.string(outcome.session.clientName),
                        "httpsEnabled" to PcControlJson.bool(config.useHttps),
                        "transportScheme" to PcControlJson.string(config.transportScheme),
                        "tlsFingerprint" to PcControlJson.string(
                            if (config.useHttps) PcControlTls.formatFingerprint(tlsFingerprint) else "",
                        ),
                        "warnings" to PcControlJson.array(config.activeWarnings().map(PcControlJson::string)),
                        "expiresAtEpochMs" to PcControlJson.num(outcome.session.expiresAtEpochMs),
                        "message" to PcControlJson.string(
                            if (config.useHttps) {
                                "Browser paired with this phone over HTTPS."
                            } else {
                                "Browser paired with this phone over unencrypted HTTP."
                            },
                        ),
                    ),
                )
            }
            is PanelPairOutcome.Rejected -> {
                store.audit(
                    event(
                        PcControlAuditTypes.PAIRING_REJECTED,
                        PcControlAuditOutcomes.DENIED,
                        outcome.auditSubject,
                    ),
                )
                panelResponse(outcome.status, panelError(outcome.errorCode, outcome.message))
            }
        }
    }

    private fun handlePanelAuthLogout(
        rawToken: String?,
        tlsFingerprint: String,
        config: PcControlPanelSecurityConfig,
        nowMs: Long,
    ): String {
        if (!config.requirePairing) {
            return panelResponse(
                200,
                PcControlJson.obj(
                    "loggedOut" to PcControlJson.bool(false),
                    "message" to PcControlJson.string("Browser pairing is disabled on the phone."),
                ),
            )
        }
        return when (val validation = authenticatePanelToken(rawToken, tlsFingerprint, config.transportScheme, nowMs)) {
            is PanelSessionValidation.Valid -> {
                store.revokePanelSession(validation.session.sessionId)
                store.audit(
                    event(
                        PcControlAuditTypes.REVOKED,
                        PcControlAuditOutcomes.OK,
                        "panel_logout:${validation.session.sessionId.take(8)}",
                    ),
                )
                panelResponse(
                    200,
                    PcControlJson.obj(
                        "loggedOut" to PcControlJson.bool(true),
                        "message" to PcControlJson.string("Panel session revoked."),
                    ),
                )
            }
            else -> panelResponse(401, panelError(validation.errorCode, validation.errorMessage))
        }
    }

    private fun handlePanelFileUpload(body: String, nowMs: Long): String {
        val result = runCatching {
            val json = JSONObject(body)
            val kindValue = json.getString("kind")
            val kind = ProjectKind.entries.firstOrNull { it.id == kindValue }
                ?: throw IllegalArgumentException("Choose a supported project type.")
            val path = json.getString("path").trim()
            require(path.length in 1..240) { "The uploaded file path is invalid." }
            require(json.optString("encoding") == "base64") { "The upload encoding is unsupported." }
            val content = runCatching { Base64.decode(json.getString("content"), Base64.DEFAULT) }
                .getOrElse { throw IllegalArgumentException("The uploaded file data is invalid.") }
            val resetProject = json.optBoolean("reset", false)
            val completeProject = json.optBoolean("complete", false)
            if (resetProject) {
                val stopped = management.manage(PcControlManagement.SERVER_STOP)
                check(stopped.accepted) { stopped.message }
            }
            val projects = ProjectWorkspaceManager(appContext)
            var workspace = projects.writePanelProjectFile(
                    kind = kind,
                    relativePath = path,
                    contents = content,
                    resetProject = resetProject,
                )
            if (completeProject) {
                workspace = projects.finalizePanelProject(kind)
            }
            store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "upload:${kind.id}"))
            PcControlJson.obj(
                "accepted" to PcControlJson.bool(true),
                "complete" to PcControlJson.bool(completeProject),
                "ready" to PcControlJson.bool(completeProject),
                "project" to PcControlJson.string(workspace.name),
                "kind" to PcControlJson.string(kind.id),
                "path" to PcControlJson.string(path),
                "bytes" to PcControlJson.num(content.size.toLong()),
                "entryPoint" to PcControlJson.nullable(workspace.entryPoint),
                "launchCommand" to PcControlJson.nullable(workspace.launchCommand),
                "availableCommands" to PcControlJson.array(
                    workspace.availableCommands.map(PcControlJson::string),
                ),
                "at" to PcControlJson.num(nowMs),
                "message" to PcControlJson.string(
                    if (completeProject) {
                        "${workspace.name} is validated and ready to start."
                    } else {
                        "Saved $path on the Android phone."
                    },
                ),
            )
        }
        return result.fold(
            onSuccess = { panelResponse(200, it) },
            onFailure = { error ->
                store.audit(event(PcControlAuditTypes.REJECTED, PcControlAuditOutcomes.ERROR, "upload"))
                panelResponse(
                    400,
                    panelError(
                        "panel_upload",
                        error.message?.takeIf(String::isNotBlank) ?: "The phone refused this source file.",
                    ),
                )
            },
        )
    }

    private fun handlePanelProjectActivation(body: String, nowMs: Long): String {
        val result = runCatching {
            val kindValue = JSONObject(body).getString("kind")
            val kind = ProjectKind.entries.firstOrNull { it.id == kindValue }
                ?: throw IllegalArgumentException("Choose a supported project type.")
            val projects = ProjectWorkspaceManager(appContext)
            val previous = projects.activeKind()
            if (previous != kind) {
                val stopped = management.manage(PcControlManagement.SERVER_STOP)
                check(stopped.accepted) { stopped.message }
            }
            val workspace = projects.prepareProject(kind)
            ProjectWorkspaceChanges.notifyChanged(kind)
            store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "activate:${kind.id}"))
            PcControlJson.obj(
                "accepted" to PcControlJson.bool(true),
                "project" to PcControlJson.string(workspace.name),
                "kind" to PcControlJson.string(kind.id),
                "at" to PcControlJson.num(nowMs),
                "message" to PcControlJson.string("${workspace.name} is now the active project."),
            )
        }
        return result.fold(
            onSuccess = { panelResponse(200, it) },
            onFailure = { error ->
                store.audit(event(PcControlAuditTypes.REJECTED, PcControlAuditOutcomes.ERROR, "activate"))
                panelResponse(
                    400,
                    panelError(
                        "panel_project",
                        error.message?.takeIf(String::isNotBlank) ?: "The phone could not activate this project.",
                    ),
                )
            },
        )
    }

    private fun handlePanelProjectRename(body: String, nowMs: Long): String {
        val result = runCatching {
            val json = JSONObject(body)
            val kind = ProjectKind.entries.firstOrNull { it.id == json.optString("kind") }
                ?: throw IllegalArgumentException("Choose a supported project type.")
            val workspace = ProjectWorkspaceManager(appContext)
                .renameProject(kind, json.optString("name"))
            store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "rename:${kind.id}"))
            PcControlJson.obj(
                "accepted" to PcControlJson.bool(true),
                "kind" to PcControlJson.string(kind.id),
                "name" to PcControlJson.string(workspace.name),
                "at" to PcControlJson.num(nowMs),
                "message" to PcControlJson.string("Project renamed to ${workspace.name}."),
            )
        }
        return result.fold(
            onSuccess = { panelResponse(200, it) },
            onFailure = { error ->
                panelResponse(
                    400,
                    panelError("panel_project_name", error.message ?: "The project could not be renamed."),
                )
            },
        )
    }

    private fun handlePanelDatabase(action: () -> String): String {
        if (!MariaDbRuntimeStatus.state.value.isRunning) {
            return panelResponse(
                409,
                panelError("panel_database_stopped", "Start MariaDB before browsing the database."),
            )
        }
        return try {
            panelResponse(200, action())
        } catch (error: IllegalArgumentException) {
            panelResponse(
                400,
                panelError(
                    "panel_database_table",
                    error.message ?: "Choose a valid database table.",
                ),
            )
        } catch (_: Exception) {
            panelResponse(
                500,
                panelError(
                    "panel_database_read",
                    "The phone could not read MariaDB. Check the database logs and try again.",
                ),
            )
        }
    }

    private fun handlePanelDatabaseImport(body: String, nowMs: Long): String {
        val preflightJson = runCatching { JSONObject(body) }.getOrNull()
        if (preflightJson?.optString("action") == "begin" && preflightJson.optBoolean("replace", false)) {
            return panelResponse(
                400,
                panelError(
                    "panel_database_import_replace_disabled",
                    "Replacing existing MariaDB tables is disabled until a complete verified backup and restore workflow is available. Use additive import instead.",
                ),
            )
        }
        if (!MariaDbRuntimeStatus.state.value.isRunning) {
            return panelResponse(
                409,
                panelError("panel_database_stopped", "Start MariaDB before importing a database."),
            )
        }
        val result = runCatching {
            val json = preflightJson ?: JSONObject(body)
            when (json.optString("action")) {
                "begin" -> {
                    val upload = databaseImporter.begin(
                        fileName = json.optString("fileName"),
                        totalBytes = json.optLong("totalBytes", -1),
                        replace = json.optBoolean("replace", false),
                    )
                    PcControlJson.obj(
                        "uploadId" to PcControlJson.string(upload.id),
                        "receivedBytes" to PcControlJson.num(upload.receivedBytes),
                        "totalBytes" to PcControlJson.num(upload.totalBytes),
                        "message" to PcControlJson.string("The phone is ready to receive the SQL dump."),
                    )
                }
                "chunk" -> {
                    require(json.optString("encoding") == "base64") {
                        "The SQL upload encoding is unsupported."
                    }
                    val content = runCatching {
                        Base64.decode(json.getString("content"), Base64.DEFAULT)
                    }.getOrElse { throw IllegalArgumentException("The SQL upload data is invalid.") }
                    val upload = databaseImporter.append(
                        id = json.optString("uploadId"),
                        offset = json.optLong("offset", -1),
                        bytes = content,
                    )
                    PcControlJson.obj(
                        "uploadId" to PcControlJson.string(upload.id),
                        "receivedBytes" to PcControlJson.num(upload.receivedBytes),
                        "totalBytes" to PcControlJson.num(upload.totalBytes),
                    )
                }
                "finish" -> {
                    val imported = databaseImporter.finish(json.optString("uploadId"))
                    store.audit(
                        event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "database_import"),
                    )
                    PcControlJson.obj(
                        "accepted" to PcControlJson.bool(true),
                        "fileName" to PcControlJson.string(imported.fileName),
                        "statements" to PcControlJson.num(imported.statements.toLong()),
                        "skippedStatements" to PcControlJson.num(imported.skippedStatements.toLong()),
                        "tableCount" to PcControlJson.num(imported.tableCount.toLong()),
                        "at" to PcControlJson.num(nowMs),
                        "message" to PcControlJson.string(
                            "Imported ${imported.fileName}: ${imported.tableCount} tables are ready.",
                        ),
                    )
                }
                else -> throw IllegalArgumentException("Choose a valid SQL import action.")
            }
        }
        return result.fold(
            onSuccess = { panelResponse(200, it) },
            onFailure = { error ->
                store.audit(event(PcControlAuditTypes.REJECTED, PcControlAuditOutcomes.ERROR, "database_import"))
                panelResponse(
                    400,
                    panelError(
                        "panel_database_import",
                        error.message?.takeIf(String::isNotBlank)
                            ?: "The phone could not import this SQL dump.",
                    ),
                )
            },
        )
    }

    private fun handlePanelAccount(): String = panelLinkoraResponse {
        runBlocking { panelAccountBody() }
    }

    private fun handlePanelDeviceStart(): String = panelLinkoraResponse {
        val authorization = runBlocking {
            linkoraApi.startDeviceAuthorization(
                clientName = "Linkora PC Panel (${android.os.Build.MODEL})",
            )
        }
        panelAuthorization = PanelAuthorization(
            authorization = authorization,
            expiresAtEpochMs = System.currentTimeMillis() + authorization.expiresInSeconds * 1_000L,
        )
        panelAwaitingBody(panelAuthorization!!)
    }

    private fun handlePanelDevicePoll(): String = panelLinkoraResponse {
        val pending = panelAuthorization
            ?: throw IllegalStateException("Start Linkora sign-in first.")
        if (System.currentTimeMillis() >= pending.expiresAtEpochMs) {
            panelAuthorization = null
            throw IllegalStateException("The sign-in request expired. Start again for a new code.")
        }
        when (val result = runBlocking {
            linkoraApi.pollDeviceToken(pending.authorization.deviceCode)
        }) {
            DeviceTokenResult.Pending -> panelAwaitingBody(pending)
            is DeviceTokenResult.Approved -> {
                tokenStore.save(result.accessToken)
                panelAuthorization = null
                runBlocking { panelAccountBody() }
            }
        }
    }

    private fun handlePanelSignOut(): String = panelLinkoraResponse {
        tokenStore.read()?.let { token ->
            runBlocking { runCatching { linkoraApi.revokeSession(token) } }
        }
        tokenStore.clear()
        panelAuthorization = null
        TunnelConnectorService.stop(appContext)
        PcControlJson.obj(
            "state" to PcControlJson.string("signed_out"),
            "message" to PcControlJson.string("Signed out from Linkora on this phone."),
        )
    }

    private fun handlePanelPublishClaim(body: String, nowMs: Long): String = panelLinkoraResponse {
        val json = JSONObject(body)
        val label = json.optString("label").trim().lowercase()
        val poolId = json.optString("poolId").trim()
        require(PANEL_HOSTNAME_LABEL.matches(label)) {
            "Use 3-63 lowercase letters, numbers, or hyphens."
        }
        require(poolId.isNotBlank()) { "Choose a Linkora domain." }
        val token = requirePanelToken()
        val access = runBlocking {
            val hostname = linkoraApi.claimManagedHostname(
                accessToken = token,
                poolId = poolId,
                label = label,
                localServiceUrl = ProjectWorkspaceManager.LOCAL_URL,
            )
            linkoraApi.createTunnel(
                accessToken = token,
                subdomainId = hostname.id,
                hostname = hostname.hostname,
                localServiceUrl = ProjectWorkspaceManager.LOCAL_URL,
            )
        }
        TunnelConnectorService.start(appContext, access.hostname, access.token)
        store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "publish:${access.hostname}"))
        publishStartedBody(access.hostname, nowMs)
    }

    private fun handlePanelPublishConnect(body: String, nowMs: Long): String = panelLinkoraResponse {
        val id = JSONObject(body).optString("id").trim()
        require(id.isNotBlank()) { "Choose a Linkora hostname." }
        val token = requirePanelToken()
        val access = runBlocking {
            val hostname = linkoraApi.getManagedHostnames(token).firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("That Linkora hostname is no longer available.")
            val tunnelId = hostname.tunnelId
                ?: throw IllegalStateException("${hostname.hostname} does not have a managed tunnel.")
            linkoraApi.connectTunnel(
                accessToken = token,
                tunnelId = tunnelId,
                localServiceUrl = ProjectWorkspaceManager.LOCAL_URL,
            )
        }
        TunnelConnectorService.start(appContext, access.hostname, access.token)
        store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "publish:${access.hostname}"))
        publishStartedBody(access.hostname, nowMs)
    }

    private fun handlePanelPublishStop(nowMs: Long): String {
        TunnelConnectorService.stop(appContext)
        store.audit(event(PcControlAuditTypes.COMMAND, PcControlAuditOutcomes.OK, "publish:stop"))
        return panelResponse(
            200,
            PcControlJson.obj(
                "accepted" to PcControlJson.bool(true),
                "state" to PcControlJson.string("stopped"),
                "at" to PcControlJson.num(nowMs),
                "message" to PcControlJson.string("Public Linkora access stopped."),
            ),
        )
    }

    private suspend fun panelAccountBody(): String {
        val token = tokenStore.read()
        if (token == null) {
            return panelAuthorization
                ?.takeIf { System.currentTimeMillis() < it.expiresAtEpochMs }
                ?.let(::panelAwaitingBody)
                ?: PcControlJson.obj("state" to PcControlJson.string("signed_out"))
        }
        return try {
            val session = linkoraApi.getSession(token)
            val pools = linkoraApi.getDomainPools(token)
            val hostnames = linkoraApi.getManagedHostnames(token)
            PcControlJson.obj(
                "state" to PcControlJson.string("signed_in"),
                "email" to PcControlJson.string(session.email),
                "hostnameQuota" to PcControlJson.num(session.hostnameQuota.toLong()),
                "tokenExpiresAt" to PcControlJson.string(session.tokenExpiresAt),
                "pools" to PcControlJson.array(pools.map { pool ->
                    PcControlJson.obj(
                        "id" to PcControlJson.string(pool.id),
                        "domain" to PcControlJson.string(pool.domain),
                    )
                }),
                "hostnames" to PcControlJson.array(hostnames.map { hostname ->
                    PcControlJson.obj(
                        "id" to PcControlJson.string(hostname.id),
                        "hostname" to PcControlJson.string(hostname.hostname),
                        "tunnelId" to PcControlJson.nullable(hostname.tunnelId),
                        "status" to PcControlJson.string(hostname.status),
                    )
                }),
            )
        } catch (error: LinkoraApiException) {
            if (error.status == 401) {
                tokenStore.clear()
                PcControlJson.obj("state" to PcControlJson.string("signed_out"))
            } else {
                throw error
            }
        }
    }

    private fun panelAwaitingBody(pending: PanelAuthorization): String = PcControlJson.obj(
        "state" to PcControlJson.string("awaiting_approval"),
        "userCode" to PcControlJson.string(pending.authorization.userCode),
        "verificationUrl" to PcControlJson.string(pending.authorization.verificationUrl),
        "expiresAt" to PcControlJson.num(pending.expiresAtEpochMs),
        "pollIntervalMs" to PcControlJson.num(pending.authorization.pollIntervalSeconds * 1_000L),
    )

    private fun publishStartedBody(hostname: String, nowMs: Long): String = PcControlJson.obj(
        "accepted" to PcControlJson.bool(true),
        "state" to PcControlJson.string("starting"),
        "hostname" to PcControlJson.string(hostname),
        "at" to PcControlJson.num(nowMs),
        "message" to PcControlJson.string("Connecting https://$hostname to the Android project."),
    )

    private fun requirePanelToken(): String = tokenStore.read()
        ?: throw LinkoraApiException(401, "Sign in to Linkora before publishing.")

    private fun panelLinkoraResponse(action: () -> String): String = try {
        panelResponse(200, action())
    } catch (error: Exception) {
        val status = when (error) {
            is LinkoraApiException -> if (error.status == 401) 401 else 502
            is IOException -> 502
            is IllegalArgumentException, is IllegalStateException -> 400
            else -> 500
        }
        panelResponse(
            status,
            panelError(
                "panel_linkora",
                error.message?.takeIf(String::isNotBlank)
                    ?: "Linkora could not complete the request.",
            ),
        )
    }

    /**
     * Records what the extension's listener is doing, for the settings screen
     * and audit. Any change in the listener's TLS certificate identity or
     * transport scheme immediately revokes all existing panel sessions.
     *
     * Returns the authoritative [PcControlRelay.TransportPolicy] so the
     * extension stays synchronized with the user's HTTPS preference after
     * restarts or network changes.
     */
    fun handleListenerState(payload: String): String {
        val state = try {
            top.linkora.pccontrol.contract.transport.PcControlRelay.decodeListenerState(payload)
        } catch (_: Exception) {
            return ""
        }
        val previous = store.listenerState()
        val now = System.currentTimeMillis()
        val tlsChanged = store.updateListenerStateAndDetectTlsChange(
            state = state.state,
            address = state.address,
            reason = state.reason,
            tlsFingerprint = state.tlsFingerprint,
            nowMs = now,
            transportScheme = state.transportScheme,
        )
        if (tlsChanged) {
            store.audit(
                event(
                    type = PcControlAuditTypes.REVOKED,
                    outcome = PcControlAuditOutcomes.OK,
                    subject = "tls_identity_changed",
                ),
            )
        }
        val stateChanged = previous.state != state.state ||
            previous.address != state.address ||
            previous.reason != state.reason ||
            previous.transportScheme != state.transportScheme
        if (stateChanged) {
            val type = when (state.state) {
                "listening" -> PcControlAuditTypes.TRANSPORT_STARTED
                "error" -> PcControlAuditTypes.REJECTED
                else -> PcControlAuditTypes.TRANSPORT_STOPPED
            }
            store.audit(
                event(
                    type = type,
                    outcome = if (state.state == "error") PcControlAuditOutcomes.ERROR else PcControlAuditOutcomes.OK,
                    subject = state.address.ifEmpty { state.reason },
                ),
            )
        }
        return PcControlRelay.encodeTransportPolicy(
            PcControlRelay.TransportPolicy(useHttps = store.panelSecurityConfig().useHttps),
        )
    }

    // --------------------------------------------------------- security policy

    fun panelSecurityConfig(): PcControlPanelSecurityConfig = store.panelSecurityConfig()

    /**
     * Changes whether browser pairing is required on the LAN panel, revoking
     * all active panel sessions and closing open pairing codes on change.
     */
    fun setRequireBrowserPairing(requirePairing: Boolean): Boolean {
        val changed = store.setRequireBrowserPairing(requirePairing)
        if (changed) {
            store.audit(
                event(
                    PcControlAuditTypes.REVOKED,
                    PcControlAuditOutcomes.OK,
                    if (requirePairing) "panel_pairing:enabled" else "panel_pairing:disabled",
                ),
            )
        }
        return changed
    }

    /**
     * Changes whether the LAN panel uses HTTPS (`https://`) or explicit plain
     * HTTP (`http://`), revoking all active panel sessions and closing open
     * pairing codes on change.
     */
    fun setUseHttps(useHttps: Boolean): Boolean {
        val changed = store.setUseHttps(useHttps)
        if (changed) {
            store.audit(
                event(
                    PcControlAuditTypes.REVOKED,
                    PcControlAuditOutcomes.OK,
                    if (useHttps) "panel_https:enabled" else "panel_https:disabled",
                ),
            )
        }
        return changed
    }

    // ----------------------------------------------------------------- pairing

    fun openPairingWindow(allowManagement: Boolean = true): PcControlTransportStore.PairingWindow {
        val window = store.openPairingWindow(System.currentTimeMillis(), allowManagement)
        store.audit(
            event(
                PcControlAuditTypes.PAIRING_OPENED,
                PcControlAuditOutcomes.OK,
                if (allowManagement) "window:manage" else "window:read_only",
            ),
        )
        return window
    }

    fun closePairingWindow() {
        store.closePairingWindow()
    }

    fun activePairingWindow(): PcControlTransportStore.PairingWindow? =
        store.pairingWindow(System.currentTimeMillis())

    fun pairedClients(): List<PcControlPairedClient> = store.pairedClients()

    fun panelSessions(): List<PcControlPanelSession> = store.activePanelSessions(System.currentTimeMillis())

    fun revokePanelSession(sessionId: String): Boolean {
        val revoked = store.revokePanelSession(sessionId)
        if (revoked) {
            store.audit(
                event(PcControlAuditTypes.REVOKED, PcControlAuditOutcomes.OK, "panel:${sessionId.take(8)}"),
            )
        }
        return revoked
    }

    fun revokeAllPanelSessions() {
        store.revokeAllPanelSessions()
        store.audit(event(PcControlAuditTypes.REVOKED, PcControlAuditOutcomes.OK, "panel:all"))
    }

    /**
     * Immediately revokes existing panel sessions and closes any open pairing
     * window ahead of regenerating the LAN TLS certificate.
     */
    fun rotateTlsIdentity(): Boolean {
        val committed = store.revokePanelSessionsAndRotateTransport()
        if (committed) {
            store.audit(event(PcControlAuditTypes.REVOKED, PcControlAuditOutcomes.OK, "tls_rotate"))
        }
        return committed
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        store.registerListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        store.unregisterListener(listener)
    }

    fun removeClient(clientId: String): Boolean {
        val removed = store.removeClient(clientId)
        if (removed) {
            store.audit(
                event(PcControlAuditTypes.CLIENT_REMOVED, PcControlAuditOutcomes.OK, clientId.take(8)),
            )
        }
        return removed
    }

    /** Revocation: drops every paired PC, revokes panel sessions, and rotates the pairing generation. */
    fun revokeAll() {
        store.removeAllClients()
        store.rotateTransportId()
        store.closePairingWindow()
        store.setListenerState("stopped", "", "revoked", System.currentTimeMillis())
        store.audit(event(PcControlAuditTypes.REVOKED, PcControlAuditOutcomes.OK, "all"))
    }

    fun recentAudit(limit: Int = 20): List<PcControlAuditEvent> = store.recentAudit(limit)

    fun setClientManagement(clientId: String, allowed: Boolean): Boolean {
        val caps = if (allowed) {
            PcControlTransportCapability.ALL.toSet()
        } else {
            setOf(PcControlTransportCapability.READ_ONLY_STATUS)
        }
        val updated = store.setClientCapabilities(clientId, caps)
        if (updated) {
            store.audit(
                event(
                    PcControlAuditTypes.COMMAND,
                    PcControlAuditOutcomes.OK,
                    if (allowed) "cap:manage:$clientId" else "cap:read_only:$clientId",
                ),
            )
        }
        return updated
    }

    fun listener(): PcControlTransportStore.ListenerSnapshot = store.listenerState()

    fun sessionEnabled(): Boolean {
        // Panel traffic already arrived through the signature-protected Binder.
        // Refresh the short-lived extension credential here so an enabled LAN
        // dashboard does not become unusable when that internal token expires.
        return sessionStore.access() is PcControlAccess.Enabled
    }

    fun sessionExpiresAt(): Long = sessionStore.snapshot().session?.expiresAtEpochMs ?: 0L

    private fun event(type: String, outcome: String, subject: String) = PcControlAuditEvent(
        type = type,
        outcome = outcome,
        subject = PcControlRedaction.message(subject, 80),
        detail = "",
        atEpochMs = System.currentTimeMillis(),
    )

    private fun errorEnvelope(code: String): String =
        top.linkora.pccontrol.contract.transport.PcControlEnvelopeCodec(
            top.linkora.pccontrol.contract.transport.PcControlTransport.ENVELOPE_HEADER,
        ).encode(mapOf("kind" to "error", "error" to code))

    private fun panelResponse(status: Int, body: String): String =
        PcControlRelay.encodeResponse(status, body)

    private fun handlePanelSqlite(path: String, body: String): String {
        val result = sqliteHandler.handle(path, body)
        store.audit(event(result.auditType, result.auditOutcome, result.auditSubject))
        return panelResponse(result.status, result.body)
    }

    private fun panelError(code: String, message: String): String = PcControlJson.obj(
        "error" to PcControlJson.string(code),
        "message" to PcControlJson.string(message),
    )

    companion object {
        private val PANEL_HOSTNAME_LABEL =
            Regex("^[a-z0-9](?:[a-z0-9-]{1,61}[a-z0-9])$")

        private val PANEL_SQLITE_ROUTES = setOf(
            PcControlPaths.PANEL_SQLITE_DATABASES,
            PcControlPaths.PANEL_SQLITE_CREATE,
            PcControlPaths.PANEL_SQLITE_TABLES,
            PcControlPaths.PANEL_SQLITE_TABLE,
            PcControlPaths.PANEL_SQLITE_QUERY,
            PcControlPaths.PANEL_SQLITE_IMPORT,
            PcControlPaths.PANEL_SQLITE_BACKUPS,
        )

        @Volatile
        private var instance: PcControlTransportController? = null

        fun get(context: Context): PcControlTransportController =
            instance ?: synchronized(this) {
                instance ?: PcControlTransportController(context).also { instance = it }
            }
    }
}

private data class PanelAuthorization(
    val authorization: DeviceAuthorization,
    val expiresAtEpochMs: Long,
)
