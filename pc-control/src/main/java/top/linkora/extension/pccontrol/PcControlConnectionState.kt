package top.linkora.extension.pccontrol

import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlSession

/**
 * What the extension currently knows about its link to the main app.
 *
 * The six states are exhaustive for this phase: a healthy session, a broker
 * that speaks an unsupported protocol, a broker that refused the caller, a
 * broker that is waiting for the user to enable PC Control, a broker that
 * cannot be reached, and a link that was lost.
 */
sealed interface PcControlConnectionState {
    data class Connected(
        val negotiatedProtocol: Int,
        val brokerVersion: String,
        val capabilities: List<PcControlCapability>,
        val session: PcControlSession?,
        val unknownFields: Map<String, String>,
    ) : PcControlConnectionState

    data class Incompatible(
        val brokerProtocol: Int,
        val supportedProtocols: IntRange,
        val message: String,
    ) : PcControlConnectionState

    data class Unauthorized(val message: String) : PcControlConnectionState

    data class ApprovalRequired(val message: String) : PcControlConnectionState

    data class Unavailable(val message: String) : PcControlConnectionState

    data object Disconnected : PcControlConnectionState
}
