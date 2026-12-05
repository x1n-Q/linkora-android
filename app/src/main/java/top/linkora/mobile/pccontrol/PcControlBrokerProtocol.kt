package top.linkora.mobile.pccontrol

import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlCapabilities
import top.linkora.pccontrol.contract.PcControlClientInfo
import top.linkora.pccontrol.contract.PcControlCompatibility
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlError
import top.linkora.pccontrol.contract.PcControlErrorCodes
import top.linkora.pccontrol.contract.PcControlFormatException
import top.linkora.pccontrol.contract.PcControlHandshakeState
import top.linkora.pccontrol.contract.PcControlHelloResponse

/**
 * Pure request handling for the broker. No Android types, so the handshake and
 * its error paths are covered by JVM unit tests while the binder shell stays
 * limited to authorization and delegation.
 *
 * Access remains closed until the user enables PC Control in the main app.
 */
sealed interface PcControlAccess {
    data object Disabled : PcControlAccess
    data class Enabled(
        val session: top.linkora.pccontrol.contract.PcControlSession,
        val capabilities: List<PcControlCapability>,
    ) : PcControlAccess
}

class PcControlBrokerProtocol(
    private val brokerVersion: String,
    private val brokerPackage: String = PcControlContract.BROKER_PACKAGE,
    private val protocolVersion: Int = PcControlContract.PROTOCOL_VERSION,
    private val accessProvider: () -> PcControlAccess = { PcControlAccess.Disabled },
    private val onConnected: (PcControlClientInfo) -> Unit = {},
) {
    fun protocolVersion(): Int = protocolVersion

    fun hello(clientInfoPayload: String): String {
        val clientInfo = try {
            PcControlClientInfo.decode(clientInfoPayload)
        } catch (error: PcControlFormatException) {
            return response(
                state = PcControlHandshakeState.REJECTED,
                negotiatedProtocol = 0,
                error = PcControlError(
                    PcControlErrorCodes.MALFORMED_PAYLOAD,
                    "The client information could not be decoded.",
                ),
            ).encode()
        }
        val negotiation = PcControlCompatibility.negotiate(
            clientProtocol = clientInfo.protocolVersion,
            brokerMinimum = PcControlContract.MIN_PROTOCOL_VERSION,
            brokerMaximum = PcControlContract.MAX_PROTOCOL_VERSION,
        )
        return if (negotiation.compatible) {
            val access = accessProvider()
            if (access is PcControlAccess.Disabled) {
                return response(
                    state = PcControlHandshakeState.REJECTED,
                    negotiatedProtocol = 0,
                    error = PcControlError(
                        PcControlErrorCodes.APPROVAL_REQUIRED,
                        "Enable PC Control in Linkora before connecting this extension.",
                    ),
                ).encode()
            }
            access as PcControlAccess.Enabled
            onConnected(clientInfo)
            response(
                state = PcControlHandshakeState.CONNECTED,
                negotiatedProtocol = negotiation.negotiatedProtocol,
                access = access,
            ).encode()
        } else {
            response(
                state = PcControlHandshakeState.INCOMPATIBLE,
                negotiatedProtocol = 0,
                error = PcControlError(
                    PcControlErrorCodes.INCOMPATIBLE_PROTOCOL,
                    "This Linkora build supports PC Control protocol " +
                        "${negotiation.minimumProtocol}..${negotiation.maximumProtocol}.",
                ),
            ).encode()
        }
    }

    fun capabilities(): String {
        val access = accessProvider()
        val capabilities = (access as? PcControlAccess.Enabled)?.capabilities.orEmpty().filter { it.granted }
        return PcControlCapabilities(protocolVersion = protocolVersion, capabilities = capabilities).encode()
    }

    private fun response(
        state: PcControlHandshakeState,
        negotiatedProtocol: Int,
        access: PcControlAccess.Enabled? = null,
        error: PcControlError? = null,
    ): PcControlHelloResponse = PcControlHelloResponse(
        state = state,
        brokerProtocol = protocolVersion,
        negotiatedProtocol = negotiatedProtocol,
        minimumProtocol = PcControlContract.MIN_PROTOCOL_VERSION,
        maximumProtocol = PcControlContract.MAX_PROTOCOL_VERSION,
        brokerPackage = brokerPackage,
        brokerVersion = brokerVersion,
        capabilities = access?.capabilities.orEmpty().filter { it.granted },
        session = access?.session,
        error = error,
    )
}
