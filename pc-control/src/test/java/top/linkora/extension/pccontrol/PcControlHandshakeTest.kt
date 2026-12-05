package top.linkora.extension.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlClientInfo
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlError
import top.linkora.pccontrol.contract.PcControlErrorCodes
import top.linkora.pccontrol.contract.PcControlHandshakeState
import top.linkora.pccontrol.contract.PcControlHelloResponse
import top.linkora.pccontrol.contract.PcControlSession

class PcControlHandshakeTest {
    private val clientInfo = PcControlHandshake.clientInfo(
        clientPackage = PcControlContract.EXTENSION_PACKAGE,
        clientVersion = "0.1.0",
    )

    private fun brokerResponse(
        state: PcControlHandshakeState = PcControlHandshakeState.CONNECTED,
        capabilities: List<PcControlCapability> = emptyList(),
        session: PcControlSession? = null,
        error: PcControlError? = null,
    ) = PcControlHelloResponse(
        state = state,
        brokerProtocol = PcControlContract.PROTOCOL_VERSION,
        negotiatedProtocol = if (state == PcControlHandshakeState.CONNECTED) {
            PcControlContract.PROTOCOL_VERSION
        } else {
            0
        },
        minimumProtocol = PcControlContract.MIN_PROTOCOL_VERSION,
        maximumProtocol = PcControlContract.MAX_PROTOCOL_VERSION,
        brokerPackage = PcControlContract.BROKER_PACKAGE,
        brokerVersion = "0.7.0",
        capabilities = capabilities,
        session = session,
        error = error,
    ).encode()

    private class FakeTransport(
        private val version: () -> Int = { PcControlContract.PROTOCOL_VERSION },
        private val response: () -> String,
        private val alive: Boolean = true,
        private val failure: Exception? = null,
    ) : PcControlBrokerTransport {
        var lastClientInfo: String? = null

        override fun isAlive() = alive

        override fun protocolVersion(): Int {
            failure?.let { throw it }
            return version()
        }

        override fun hello(clientInfo: String): String {
            lastClientInfo = clientInfo
            failure?.let { throw it }
            return response()
        }
    }

    @Test
    fun connectedResponseBecomesConnectedState() {
        val capability = PcControlCapability(
            "local_session",
            PcControlContract.PROTOCOL_VERSION,
            granted = true,
        )
        val session = PcControlSession("dGVzdC10b2tlbg", 1_800_000L)
        val transport = FakeTransport(
            response = { brokerResponse(capabilities = listOf(capability), session = session) },
        )

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertTrue(state is PcControlConnectionState.Connected)
        state as PcControlConnectionState.Connected
        assertEquals(PcControlContract.PROTOCOL_VERSION, state.negotiatedProtocol)
        assertEquals("0.7.0", state.brokerVersion)
        assertEquals(listOf(capability), state.capabilities)
        assertEquals(session, state.session)
        assertEquals(clientInfo.encode(), transport.lastClientInfo)
    }

    @Test
    fun approvalRequiredResponseBecomesApprovalRequiredState() {
        val transport = FakeTransport(
            response = {
                brokerResponse(
                    state = PcControlHandshakeState.REJECTED,
                    error = PcControlError(
                        PcControlErrorCodes.APPROVAL_REQUIRED,
                        "Enable PC Control in Linkora.",
                    ),
                )
            },
        )

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertEquals(
            "Enable PC Control in Linkora.",
            (state as PcControlConnectionState.ApprovalRequired).message,
        )
    }

    @Test
    fun unknownResponseFieldsAreRetained() {
        val transport = FakeTransport(response = { brokerResponse() + "\nfutureBrokerField=1" })

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertEquals(
            mapOf("futureBrokerField" to "1"),
            (state as PcControlConnectionState.Connected).unknownFields,
        )
    }

    @Test
    fun unsupportedBrokerVersionBecomesIncompatibleWithoutHello() {
        val transport = FakeTransport(version = { 9 }, response = { error("hello must not be called") })

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertTrue(state is PcControlConnectionState.Incompatible)
        assertEquals(9, (state as PcControlConnectionState.Incompatible).brokerProtocol)
    }

    @Test
    fun brokerReportedIncompatibilityBecomesIncompatible() {
        val transport = FakeTransport(
            response = {
                brokerResponse(
                    state = PcControlHandshakeState.INCOMPATIBLE,
                    error = PcControlError(PcControlErrorCodes.INCOMPATIBLE_PROTOCOL, "Too old."),
                )
            },
        )

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertEquals("Too old.", (state as PcControlConnectionState.Incompatible).message)
    }

    @Test
    fun securityExceptionBecomesUnauthorized() {
        val transport = FakeTransport(
            response = { error("unreachable") },
            failure = SecurityException("denied"),
        )

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertTrue(state is PcControlConnectionState.Unauthorized)
        assertEquals("denied", (state as PcControlConnectionState.Unauthorized).message)
    }

    @Test
    fun deadBinderBecomesDisconnected() {
        val transport = FakeTransport(response = { error("unreachable") }, alive = false)

        assertEquals(PcControlConnectionState.Disconnected, PcControlHandshake.perform(transport, clientInfo))
    }

    @Test
    fun deadObjectDuringHelloBecomesDisconnected() {
        val transport = FakeTransport(
            response = { error("unreachable") },
            failure = PcControlTransportException(PcControlTransportException.Kind.DISCONNECTED),
        )

        assertEquals(PcControlConnectionState.Disconnected, PcControlHandshake.perform(transport, clientInfo))
    }

    @Test
    fun failedTransactionBecomesUnavailable() {
        val transport = FakeTransport(
            response = { error("unreachable") },
            failure = PcControlTransportException(PcControlTransportException.Kind.UNAVAILABLE),
        )

        assertTrue(PcControlHandshake.perform(transport, clientInfo) is PcControlConnectionState.Unavailable)
    }

    @Test
    fun malformedResponseBecomesUnavailable() {
        val transport = FakeTransport(response = { "garbage" })

        assertTrue(PcControlHandshake.perform(transport, clientInfo) is PcControlConnectionState.Unavailable)
    }

    @Test
    fun rejectedHandshakeBecomesUnavailable() {
        val transport = FakeTransport(
            response = {
                brokerResponse(
                    state = PcControlHandshakeState.REJECTED,
                    error = PcControlError(PcControlErrorCodes.REJECTED_REQUEST, "Bad client."),
                )
            },
        )

        val state = PcControlHandshake.perform(transport, clientInfo)

        assertEquals("Bad client.", (state as PcControlConnectionState.Unavailable).message)
    }

    @Test
    fun clientInfoCarriesTheContractProtocolVersion() {
        val encoded = PcControlClientInfo.decode(PcControlHandshake.clientInfo("p", "1.0").encode())

        assertEquals(PcControlContract.PROTOCOL_VERSION, encoded.protocolVersion)
    }
}
