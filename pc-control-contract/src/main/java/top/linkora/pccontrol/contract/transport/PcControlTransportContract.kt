package top.linkora.pccontrol.contract.transport

/**
 * Constants for the local-only PC Control transport.
 *
 * The transport is a plain HTTP/1.1 listener bound to one private (RFC 1918)
 * IPv4 address of the phone. It never binds loopback or a public address, and
 * it is never reachable through a relay. Every request carries an HMAC proof
 * derived from the device secret established during pairing, and every response
 * body is AES-GCM sealed with a per-request key, so the listener is useless
 * without a paired client.
 */
object PcControlTransport {
    /** Header of every transport envelope payload (same key/value grammar as pcc/1). */
    const val ENVELOPE_HEADER = "pct/1"

    /** Default TCP port offered on the phone's LAN address. */
    const val DEFAULT_PORT = 47824

    /** UDP port used for the optional discovery probe (never carries secrets). */
    const val DISCOVERY_PORT = 47823
    const val DISCOVERY_REQUEST = "LINKORA-PC-DISCOVER/1"
    const val DISCOVERY_RESPONSE = "LINKORA-PC-HERE/1"

    /** Hard bounds for the listener. Everything outside them is rejected. */
    const val MAX_HEADER_BYTES = 4_096
    const val MAX_BODY_BYTES = 192 * 1_024
    const val MAX_RESPONSE_BYTES = 49_152
    const val MAX_BUNDLED_ASSET_BYTES = 512 * 1_024
    const val MAX_CONCURRENT_CONNECTIONS = 8
    const val SOCKET_TIMEOUT_MS = 5_000
    const val MAX_PATH_CHARS = 128
    const val MAX_QUERY_CHARS = 96

    /** Bounds for read-only data returned to a paired PC. */
    const val MAX_LOG_LINES = 80
    const val MAX_LOG_LINE_CHARS = 300
    const val MAX_PROJECT_FILES = 40
    const val MAX_PROJECTS = 12
    const val MAX_PROCESSES = 32
    const val MAX_INTERFACES = 16
    const val MAX_EVENTS = 50

    /** Authentication bounds. */
    const val CLOCK_SKEW_MS = 60_000L
    const val MAX_NONCES_PER_CLIENT = 256
    const val RATE_CAPACITY = 20
    const val RATE_REFILL_TOKENS = 20
    const val RATE_REFILL_WINDOW_MS = 10_000L
    const val MAX_PAIRED_CLIENTS = 8

    /** Pairing window bounds. */
    const val PAIRING_CODE_TTL_MS = 120_000L
    const val PAIRING_CODE_LENGTH = 8
    const val PAIRING_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val MAX_PAIRING_ATTEMPTS = 5
    const val MAX_CLIENT_NAME_CHARS = 64

    /** Length of the public session id handed to the extension in Phase 2. */
    const val SESSION_ID_CHARS = 22

    /** Per-client browser/API session bounds for the phone-hosted LAN panel. */
    const val HEADER_PANEL_SESSION = "x-linkora-session"
    const val PANEL_SESSION_TTL_MS = 8L * 60L * 60L * 1_000L
    const val MAX_PANEL_SESSIONS = 8
    const val MAX_RETAINED_REVOKED_SESSIONS = 16
}

object PcControlPaths {
    const val STATUS = "/v1/status"
    const val OVERVIEW = "/v1/overview"
    const val PROJECTS = "/v1/projects"
    const val RUNTIME = "/v1/runtime"
    const val PROCESSES = "/v1/processes"
    const val STORAGE = "/v1/storage"
    const val NETWORK = "/v1/network"
    const val LOGS = "/v1/logs"
    const val EVENTS = "/v1/events"
    const val DATABASE = "/v1/database"
    const val DEVICES = "/v1/devices"
    const val SETTINGS = "/v1/settings"

    /** Per-client pairing and session endpoints for the LAN panel. */
    const val PANEL_AUTH_STATUS = "/v1/panel/auth/status"
    const val PANEL_AUTH_PAIR = "/v1/panel/auth/pair"
    const val PANEL_AUTH_LOGOUT = "/v1/panel/auth/logout"

    /** Source-file upload used only by the signed phone-hosted panel. */
    const val PANEL_PROJECT_FILE = "/v1/panel/projects/file"

    /** Selects one of the phone's fixed project kinds from the signed panel. */
    const val PANEL_PROJECT_ACTIVATE = "/v1/panel/projects/activate"

    const val PANEL_PROJECT_RENAME = "/v1/panel/projects/rename"
    const val PANEL_DATABASE_TABLES = "/v1/panel/database/tables"
    const val PANEL_DATABASE_TABLE = "/v1/panel/database/table"
    const val PANEL_DATABASE_IMPORT = "/v1/panel/database/import"
    const val PANEL_SQLITE_DATABASES = "/v1/panel/sqlite/databases"
    const val PANEL_SQLITE_CREATE = "/v1/panel/sqlite/create"
    const val PANEL_SQLITE_TABLES = "/v1/panel/sqlite/tables"
    const val PANEL_SQLITE_TABLE = "/v1/panel/sqlite/table"
    const val PANEL_SQLITE_QUERY = "/v1/panel/sqlite/query"
    const val PANEL_SQLITE_IMPORT = "/v1/panel/sqlite/import"
    const val PANEL_SQLITE_BACKUPS = "/v1/panel/sqlite/backups"
    const val PANEL_SNAPSHOT = "/v1/panel/snapshot"
    const val PANEL_ACCOUNT = "/v1/panel/account"
    const val PANEL_ACCOUNT_DEVICE_START = "/v1/panel/account/device/start"
    const val PANEL_ACCOUNT_DEVICE_POLL = "/v1/panel/account/device/poll"
    const val PANEL_ACCOUNT_SIGN_OUT = "/v1/panel/account/sign-out"
    const val PANEL_PUBLISH_CLAIM = "/v1/panel/publish/claim"
    const val PANEL_PUBLISH_CONNECT = "/v1/panel/publish/connect"
    const val PANEL_PUBLISH_STOP = "/v1/panel/publish/stop"
    const val PANEL_V2_RUNTIME_ACTION = "/v1/panel/v2/runtime/action"
    const val PANEL_VALKEY_ACTION = "/v1/panel/valkey/action"
    const val PANEL_NGINX_ACTION = "/v1/panel/nginx/action"
    const val PANEL_MODULAR_ACTION = "/v1/panel/modular/action"

    val PANEL_POST = setOf(
        PANEL_AUTH_PAIR,
        PANEL_AUTH_LOGOUT,
        PANEL_PROJECT_FILE,
        PANEL_PROJECT_ACTIVATE,
        PANEL_PROJECT_RENAME,
        PANEL_DATABASE_TABLE,
        PANEL_DATABASE_IMPORT,
        PANEL_SQLITE_DATABASES,
        PANEL_SQLITE_CREATE,
        PANEL_SQLITE_TABLES,
        PANEL_SQLITE_TABLE,
        PANEL_SQLITE_QUERY,
        PANEL_SQLITE_IMPORT,
        PANEL_SQLITE_BACKUPS,
        PANEL_ACCOUNT_DEVICE_START,
        PANEL_ACCOUNT_DEVICE_POLL,
        PANEL_ACCOUNT_SIGN_OUT,
        PANEL_PUBLISH_CLAIM,
        PANEL_PUBLISH_CONNECT,
        PANEL_PUBLISH_STOP,
        PANEL_V2_RUNTIME_ACTION,
        PANEL_VALKEY_ACTION,
        PANEL_NGINX_ACTION,
        PANEL_MODULAR_ACTION,
    )

    val PANEL_ALL = PANEL_POST + setOf(
        PANEL_AUTH_STATUS,
        PANEL_SNAPSHOT,
        PANEL_ACCOUNT,
        PANEL_DATABASE_TABLES,
    )

    /**
     * Management endpoints. Each one is a fixed action on the active project
     * server or the bundled database; none carries a path, id or command
     * argument, so a paired PC can never address anything else.
     */
    const val SERVER_START = "/v1/server/start"
    const val SERVER_STOP = "/v1/server/stop"
    const val SERVER_RESTART = "/v1/server/restart"
    const val DATABASE_START = "/v1/database/start"
    const val DATABASE_STOP = "/v1/database/stop"

    val READ_ONLY = setOf(
        STATUS,
        OVERVIEW,
        PROJECTS,
        RUNTIME,
        PROCESSES,
        STORAGE,
        NETWORK,
        LOGS,
        EVENTS,
        DATABASE,
        DEVICES,
        SETTINGS,
    )
    val MANAGEMENT = setOf(SERVER_START, SERVER_STOP, SERVER_RESTART, DATABASE_START, DATABASE_STOP)

    fun isReadOnly(path: String): Boolean = path in READ_ONLY

    fun isManagement(path: String): Boolean = path in MANAGEMENT
}

object PcControlTransportErrors {
    const val UNAUTHORIZED = "transport_unauthorized"
    const val CAPABILITY_DENIED = "transport_capability_denied"
    const val REPLAY = "transport_replay"
    const val STALE_TIMESTAMP = "transport_stale"
    const val EXPIRED_SESSION = "transport_session_expired"
    const val DISABLED = "transport_disabled"
    const val RATE_LIMITED = "transport_rate_limited"
    const val MALFORMED = "transport_malformed"
    const val PAIRING_CLOSED = "transport_pairing_closed"
    const val PAIRING_DENIED = "transport_pairing_denied"
    const val PAIRING_RATE_LIMITED = "transport_pairing_rate_limited"
    const val NOT_FOUND = "transport_not_found"
    const val METHOD_NOT_ALLOWED = "transport_method_not_allowed"
    const val PAYLOAD_TOO_LARGE = "transport_payload_too_large"
    const val UNAVAILABLE = "transport_unavailable"
    const val INTERNAL = "transport_internal"
}

/** Capabilities advertised by the transport in its status reply. */
object PcControlTransportCapability {
    const val READ_ONLY_STATUS = "status.readonly"
    const val MANAGE_SERVERS = "servers.manage"

    val ALL = listOf(READ_ONLY_STATUS, MANAGE_SERVERS)
}
