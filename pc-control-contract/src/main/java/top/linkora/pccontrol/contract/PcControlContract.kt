package top.linkora.pccontrol.contract

/**
 * Shared, versioned constants for the Linkora PC Control extension.
 *
 * Protocol versions are cumulative: a client that speaks version N understands
 * every response up to N, and brokers ignore fields they do not recognize.
 * Bump [PROTOCOL_VERSION] only when the meaning of a field changes or a new
 * required field is added; additive optional fields stay in the same version.
 */
object PcControlContract {
    const val PROTOCOL_VERSION = 3
    const val MIN_PROTOCOL_VERSION = 3
    const val MAX_PROTOCOL_VERSION = 3

    /** Package of the main Linkora app, which owns the broker. */
    const val BROKER_PACKAGE = "top.linkora.mobile"
    const val BROKER_SERVICE_CLASS = "top.linkora.mobile.pccontrol.PcControlBrokerService"
    const val BROKER_ACTION = "top.linkora.pccontrol.BROKER"

    /** Package of the separately installed, headless PC Control extension. */
    const val EXTENSION_PACKAGE = "top.linkora.extension.pccontrol"
    const val EXTENSION_SERVICE_CLASS =
        "top.linkora.extension.pccontrol.PcControlLanService"
    const val EXTENSION_HOST_ACTION =
        "top.linkora.pccontrol.extension.BIND_LISTENER_HOST"

    /** Signature-level permission that protects the broker service. */
    const val PERMISSION = "top.linkora.permission.PC_CONTROL_BROKER"

    /** Header of every pcc/1 payload. */
    const val WIRE_HEADER = "pcc/1"

    /** Upper bound for a caller-supplied payload; the broker rejects anything larger. */
    const val MAX_PAYLOAD_CHARS = 16_384

    fun isSupportedProtocol(version: Int): Boolean =
        version in MIN_PROTOCOL_VERSION..MAX_PROTOCOL_VERSION
}

object PcControlCapabilityIds {
    const val LOCAL_SESSION = "session.local"
    const val READ_ONLY_STATUS = "status.readonly"
}
