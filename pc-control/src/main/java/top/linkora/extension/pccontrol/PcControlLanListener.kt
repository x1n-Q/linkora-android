package top.linkora.extension.pccontrol

import top.linkora.pccontrol.contract.transport.PanelAuthHeader
import top.linkora.pccontrol.contract.transport.PcControlEnvelopeCodec
import top.linkora.pccontrol.contract.transport.PcControlHttpHandler
import top.linkora.pccontrol.contract.transport.PcControlHttpRequest
import top.linkora.pccontrol.contract.transport.PcControlHttpResponse
import top.linkora.pccontrol.contract.transport.PcControlHttpServer
import top.linkora.pccontrol.contract.transport.PcControlPaths
import top.linkora.pccontrol.contract.transport.PcControlRelay
import top.linkora.pccontrol.contract.transport.PcControlTls
import top.linkora.pccontrol.contract.transport.PcControlTlsMaterial
import top.linkora.pccontrol.contract.transport.PcControlTransport
import top.linkora.pccontrol.contract.transport.PcControlTransportErrors
import java.net.InetAddress

/**
 * The extension's phone-hosted management listener.
 *
 * It binds one private LAN address—using TLS 1.2/1.3 by default, or plain HTTP
 * only when the user has explicitly disabled HTTPS on the phone—serves the
 * bundled dashboard, and forwards allow-listed data and management routes to
 * the main app over the signature-protected Binder link. When HTTPS is enabled,
 * TLS initialization fails closed and never silently falls back to HTTP.
 */
class PcControlLanListener(
    private val link: () -> PcControlBrokerLink?,
    private val assetLoader: (String) -> ByteArray? = { null },
    private val port: Int = PcControlTransport.DEFAULT_PORT,
    private val useHttps: Boolean = true,
    private val tlsProvider: (InetAddress) -> PcControlTlsMaterial? = { null },
    private val onFatalState: (reason: String) -> Unit = {},
    initialTlsFingerprint: String? = null,
) {
    private var server: PcControlHttpServer? = null
    private var address: InetAddress? = null
    @Volatile
    private var activeTlsFingerprint: String? =
        if (useHttps) initialTlsFingerprint?.takeIf(PcControlTls::isValidFingerprint) else null

    @Volatile
    var lastFailure: String? = null
        private set

    val isListening: Boolean get() = server?.isRunning == true

    val isHttpsActive: Boolean get() = useHttps

    val boundPort: Int get() = server?.boundPort ?: -1

    val boundAddress: String get() = address?.hostAddress.orEmpty()

    val boundTlsFingerprint: String get() = if (useHttps) activeTlsFingerprint.orEmpty() else ""

    val boundTransportScheme: String get() = if (useHttps) "https" else "http"

    sealed interface StartResult {
        data class Started(
            val address: String,
            val port: Int,
            val tlsFingerprint: String,
            val transportScheme: String = if (tlsFingerprint.isNotEmpty()) "https" else "http",
        ) : StartResult

        data class Failed(val reason: String) : StartResult
    }

    fun start(): StartResult {
        stop()
        val selection = top.linkora.pccontrol.contract.transport.PcControlLanAddress.select()
        if (selection !is top.linkora.pccontrol.contract.transport.PcControlLanAddress.Selection.Available) {
            lastFailure = selection.toString()
            return StartResult.Failed("No private LAN address is available.")
        }
        val target = selection.address
        val tlsMaterial = if (useHttps) {
            val created = runCatching { tlsProvider(target) }.getOrNull()
            if (created == null || !PcControlTls.isValidFingerprint(created.sha256FingerprintHex)) {
                val reason = "Encrypted HTTPS transport could not be initialized for this LAN address."
                lastFailure = reason
                fail(reason)
                return StartResult.Failed(reason)
            }
            created
        } else {
            null
        }
        val next = PcControlHttpServer(
            handler = PcControlHttpHandler { request -> handle(request) },
            port = port,
            sslContext = tlsMaterial?.sslContext,
        )
        return try {
            activeTlsFingerprint = tlsMaterial?.sha256FingerprintHex
            next.start(target)
            server = next
            address = target
            lastFailure = null
            StartResult.Started(
                address = target.hostAddress ?: "",
                port = next.boundPort,
                tlsFingerprint = tlsMaterial?.sha256FingerprintHex.orEmpty(),
                transportScheme = if (useHttps) "https" else "http",
            )
        } catch (error: Exception) {
            activeTlsFingerprint = null
            lastFailure = error.message
            val label = if (useHttps) "HTTPS" else "HTTP"
            fail("The $label LAN listener could not start: ${error.message}")
            StartResult.Failed(error.message ?: "The $label LAN listener could not start.")
        }
    }

    fun stop() {
        server?.stop()
        server = null
        address = null
        activeTlsFingerprint = null
    }

    internal fun handle(request: PcControlHttpRequest): PcControlHttpResponse {
        val activeFp = if (useHttps) {
            activeTlsFingerprint?.takeIf(PcControlTls::isValidFingerprint)
                ?: return json(
                    503,
                    "{\"error\":\"panel_tls_required\",\"message\":\"Encrypted HTTPS transport is not active.\"}",
                )
        } else {
            null
        }
        staticAsset(request)?.let { return it }

        val target = panelRoute(request.path)
            ?: return json(404, "{\"error\":\"panel_not_found\",\"message\":\"This panel route does not exist.\"}")
        val expectedMethod = if (
            target in PcControlPaths.MANAGEMENT ||
            target in PcControlPaths.PANEL_POST
        ) {
            "POST"
        } else {
            "GET"
        }
        if (request.method != expectedMethod) {
            return json(405, "{\"error\":\"panel_method\",\"message\":\"This method is not allowed.\"}")
        }
        if (request.method == "POST" && request.headers[PANEL_HEADER] != "1") {
            return json(403, "{\"error\":\"panel_origin\",\"message\":\"Open the action from the Linkora panel.\"}")
        }
        val link = link()
        if (link == null || !link.isAlive()) {
            return json(503, "{\"error\":\"panel_unavailable\",\"message\":\"The Linkora app is not reachable.\"}")
        }
        val panelToken = PanelAuthHeader.extractBearerToken(request.headers)
        val relayEnvelope = if (useHttps) {
            PanelAuthHeader.encodeRelayEnvelope(requireNotNull(activeFp), panelToken)
        } else {
            PanelAuthHeader.encodeHttpRelayEnvelope(panelToken)
        }
        val relayRequest = PcControlRelay.encodeRequest(
            PcControlRelay.Request(
                method = request.method,
                path = target,
                limit = request.query["limit"],
                envelope = relayEnvelope,
                body = request.body,
                remoteLabel = label(request.remoteAddress),
                source = request.query["source"],
            ),
        )
        val relayResponse = try {
            link.panel(relayRequest)
        } catch (error: PcControlLinkException) {
            fail("The Linkora app became unreachable.")
            return json(503, "{\"error\":\"panel_unavailable\",\"message\":\"The Linkora app became unreachable.\"}")
        } catch (error: SecurityException) {
            fail("The Linkora app refused the PC Control link.")
            return json(503, "{\"error\":\"panel_unavailable\",\"message\":\"The Linkora app refused the extension.\"}")
        }
        val (status, body) = try {
            PcControlRelay.decodeResponse(relayResponse)
        } catch (error: Exception) {
            return json(500, "{\"error\":\"panel_internal\",\"message\":\"The phone returned an invalid response.\"}")
        }
        return json(status, body)
    }

    private fun staticAsset(request: PcControlHttpRequest): PcControlHttpResponse? {
        if (request.method != "GET") return null
        val asset = when (request.path) {
            "/", "/index.html" -> "panel/index.html" to "text/html; charset=utf-8"
            "/app.css" -> "panel/app.css" to "text/css; charset=utf-8"
            "/app.js" -> "panel/app.js" to "text/javascript; charset=utf-8"
            else -> return null
        }
        val bytes = assetLoader(asset.first)
            ?: return json(503, "{\"error\":\"panel_asset\",\"message\":\"The dashboard asset is unavailable.\"}")
        return PcControlHttpResponse(200, bytes, asset.second, bundledAsset = true)
    }

    private fun json(status: Int, body: String) = PcControlHttpResponse(
        status = status,
        body = body.toByteArray(Charsets.UTF_8),
        contentType = "application/json; charset=utf-8",
    )

    private fun fail(reason: String) {
        lastFailure = reason
        onFatalState(reason)
    }

    private fun label(remote: String): String {
        // Keep only what an operator needs: the last octet of a LAN address.
        val trimmed = remote.trim()
        if (trimmed.count { it == '.' } != 3) return "lan"
        return "lan-${trimmed.substringAfterLast('.')}"
    }

    companion object {
        private const val PANEL_HEADER = "x-linkora-panel"
        private val PANEL_ROUTES = mapOf(
            "/api/auth/status" to PcControlPaths.PANEL_AUTH_STATUS,
            "/api/auth/pair" to PcControlPaths.PANEL_AUTH_PAIR,
            "/api/auth/logout" to PcControlPaths.PANEL_AUTH_LOGOUT,
            "/api/status" to PcControlPaths.STATUS,
            "/api/overview" to PcControlPaths.OVERVIEW,
            "/api/projects" to PcControlPaths.PROJECTS,
            "/api/runtimes" to PcControlPaths.RUNTIME,
            "/api/processes" to PcControlPaths.PROCESSES,
            "/api/storage" to PcControlPaths.STORAGE,
            "/api/network" to PcControlPaths.NETWORK,
            "/api/logs" to PcControlPaths.LOGS,
            "/api/events" to PcControlPaths.EVENTS,
            "/api/database" to PcControlPaths.DATABASE,
            "/api/database/tables" to PcControlPaths.PANEL_DATABASE_TABLES,
            "/api/database/table" to PcControlPaths.PANEL_DATABASE_TABLE,
            "/api/database/import" to PcControlPaths.PANEL_DATABASE_IMPORT,
            "/api/sqlite/databases" to PcControlPaths.PANEL_SQLITE_DATABASES,
            "/api/sqlite/create" to PcControlPaths.PANEL_SQLITE_CREATE,
            "/api/sqlite/tables" to PcControlPaths.PANEL_SQLITE_TABLES,
            "/api/sqlite/table" to PcControlPaths.PANEL_SQLITE_TABLE,
            "/api/sqlite/query" to PcControlPaths.PANEL_SQLITE_QUERY,
            "/api/sqlite/import" to PcControlPaths.PANEL_SQLITE_IMPORT,
            "/api/sqlite/backups" to PcControlPaths.PANEL_SQLITE_BACKUPS,
            "/api/snapshot" to PcControlPaths.PANEL_SNAPSHOT,
            "/api/device" to PcControlPaths.DEVICES,
            "/api/settings" to PcControlPaths.SETTINGS,
            "/api/projects/file" to PcControlPaths.PANEL_PROJECT_FILE,
            "/api/projects/activate" to PcControlPaths.PANEL_PROJECT_ACTIVATE,
            "/api/projects/rename" to PcControlPaths.PANEL_PROJECT_RENAME,
            "/api/account" to PcControlPaths.PANEL_ACCOUNT,
            "/api/account/device/start" to PcControlPaths.PANEL_ACCOUNT_DEVICE_START,
            "/api/account/device/poll" to PcControlPaths.PANEL_ACCOUNT_DEVICE_POLL,
            "/api/account/sign-out" to PcControlPaths.PANEL_ACCOUNT_SIGN_OUT,
            "/api/publish/claim" to PcControlPaths.PANEL_PUBLISH_CLAIM,
            "/api/publish/connect" to PcControlPaths.PANEL_PUBLISH_CONNECT,
            "/api/publish/stop" to PcControlPaths.PANEL_PUBLISH_STOP,
            "/api/server/start" to PcControlPaths.SERVER_START,
            "/api/server/stop" to PcControlPaths.SERVER_STOP,
            "/api/server/restart" to PcControlPaths.SERVER_RESTART,
            "/api/database/start" to PcControlPaths.DATABASE_START,
            "/api/database/stop" to PcControlPaths.DATABASE_STOP,
            "/api/v2/runtime/action" to PcControlPaths.PANEL_V2_RUNTIME_ACTION,
            "/api/valkey/action" to PcControlPaths.PANEL_VALKEY_ACTION,
            "/api/nginx/action" to PcControlPaths.PANEL_NGINX_ACTION,
            "/api/modular/action" to PcControlPaths.PANEL_MODULAR_ACTION,
        )

        internal fun panelRoute(path: String): String? = PANEL_ROUTES[path]

        /** Error codes that mean the session is over, so the socket must close. */
        private val TERMINAL_ERRORS = setOf(
            PcControlTransportErrors.DISABLED,
            PcControlTransportErrors.EXPIRED_SESSION,
        )

        /**
         * True when a sealed authority reply ends the session. A denial aimed at
         * one client ([PcControlTransportErrors.UNAUTHORIZED] included) is not
         * terminal, so an unpaired LAN peer cannot shut the listener down.
         */
        internal fun isTerminalReply(body: String): Boolean = try {
            PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).decode(body)["error"] in TERMINAL_ERRORS
        } catch (_: Exception) {
            false
        }
    }
}
