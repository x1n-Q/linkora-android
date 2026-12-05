package top.linkora.extension.pccontrol

/** Narrow view of the broker used by the LAN listener, kept Android-free. */
interface PcControlBrokerLink {
    fun isAlive(): Boolean

    /** Relays one pct/relay/1 request and returns the pct/relay/1 response. */
    fun transport(request: String): String

    /** Serves one browser-panel request through the signed app boundary. */
    fun panel(request: String): String

    /** Reports listener lifecycle (started/stopped/error) for the audit trail. */
    fun transportState(state: String): String
}

/** Raised when the broker cannot be reached while serving a request. */
class PcControlLinkException(message: String) : Exception(message)
