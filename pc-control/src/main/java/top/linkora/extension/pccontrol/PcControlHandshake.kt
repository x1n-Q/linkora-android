package top.linkora.extension.pccontrol

import top.linkora.pccontrol.contract.PcControlClientInfo
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlErrorCodes
import top.linkora.pccontrol.contract.PcControlFormatException
import top.linkora.pccontrol.contract.PcControlHandshakeState
import top.linkora.pccontrol.contract.PcControlHelloResponse

/**
 * Performs the versioned handshake and maps every outcome into one of the
 * extension's five connection states.
 *
 * A `SecurityException` means the broker verified the caller and refused it, so
 * it is reported as [PcControlConnectionState.Unauthorized] rather than a
 * generic failure. A dead binder or a failed transaction is a lost connection;
 * a malformed or rejected response leaves the broker effectively unavailable.
 */
object PcControlHandshake {
    fun clientInfo(
        clientPackage: String,
        clientVersion: String,
        protocolVersion: Int = PcControlContract.PROTOCOL_VERSION,
    ): PcControlClientInfo = PcControlClientInfo(
        protocolVersion = protocolVersion,
        clientPackage = clientPackage,
        clientVersion = clientVersion,
    )

    fun perform(
        transport: PcControlBrokerTransport,
        clientInfo: PcControlClientInfo,
    ): PcControlConnectionState {
        if (!transport.isAlive()) {
            return PcControlConnectionState.Disconnected
        }
        return try {
            val brokerProtocol = transport.protocolVersion()
            if (!PcControlContract.isSupportedProtocol(brokerProtocol)) {
                return PcControlConnectionState.Incompatible(
                    brokerProtocol = brokerProtocol,
                    supportedProtocols = PcControlContract.MIN_PROTOCOL_VERSION..PcControlContract.MAX_PROTOCOL_VERSION,
                    message = "The Linkora app speaks PC Control protocol $brokerProtocol; " +
                        "this extension supports ${PcControlContract.MIN_PROTOCOL_VERSION}" +
                        "..${PcControlContract.MAX_PROTOCOL_VERSION}.",
                )
            }
            val response = PcControlHelloResponse.decode(transport.hello(clientInfo.encode()))
            when (response.state) {
                PcControlHandshakeState.CONNECTED -> PcControlConnectionState.Connected(
                    negotiatedProtocol = response.negotiatedProtocol,
                    brokerVersion = response.brokerVersion,
                    capabilities = response.capabilities,
                    session = response.session,
                    unknownFields = response.extras,
                )

                PcControlHandshakeState.INCOMPATIBLE -> PcControlConnectionState.Incompatible(
                    brokerProtocol = response.brokerProtocol,
                    supportedProtocols = response.minimumProtocol..response.maximumProtocol,
                    message = response.error?.message
                        ?: "The Linkora app rejected this extension's protocol version.",
                )

                PcControlHandshakeState.REJECTED -> {
                    val error = response.error
                    if (error?.code == PcControlErrorCodes.APPROVAL_REQUIRED) {
                        PcControlConnectionState.ApprovalRequired(error.message)
                    } else {
                        PcControlConnectionState.Unavailable(
                            error?.message ?: "The Linkora app rejected the handshake.",
                        )
                    }
                }
            }
        } catch (error: SecurityException) {
            PcControlConnectionState.Unauthorized(
                error.message ?: "The Linkora app refused to authorize this extension.",
            )
        } catch (error: PcControlTransportException) {
            when (error.kind) {
                PcControlTransportException.Kind.DISCONNECTED -> PcControlConnectionState.Disconnected
                PcControlTransportException.Kind.UNAVAILABLE -> PcControlConnectionState.Unavailable(
                    error.message ?: "The Linkora app could not complete the handshake.",
                )
            }
        } catch (error: PcControlFormatException) {
            PcControlConnectionState.Unavailable("The Linkora app returned an unreadable handshake response.")
        }
    }
}
