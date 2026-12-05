package top.linkora.mobile.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.PcControlCapabilities
import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlCapabilityIds
import top.linkora.pccontrol.contract.PcControlClientInfo
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlErrorCodes
import top.linkora.pccontrol.contract.PcControlHandshakeState
import top.linkora.pccontrol.contract.PcControlHelloResponse
import top.linkora.pccontrol.contract.PcControlSession
import java.util.concurrent.atomic.AtomicInteger

class PcControlBrokerProtocolTest {
    private val session = PcControlSession(token = "dGVzdC10b2tlbg", expiresAtEpochMs = 1_800_000L)
    private val localSession = PcControlCapability(
        id = PcControlCapabilityIds.LOCAL_SESSION,
        protocolVersion = PcControlContract.PROTOCOL_VERSION,
        granted = true,
    )

    private fun clientInfo(protocolVersion: Int = PcControlContract.PROTOCOL_VERSION) = PcControlClientInfo(
        protocolVersion = protocolVersion,
        clientPackage = PcControlContract.EXTENSION_PACKAGE,
        clientVersion = "0.1.0",
    ).encode()

    private fun enabledProtocol(
        handshakeCount: AtomicInteger = AtomicInteger(),
        capabilities: List<PcControlCapability> = listOf(localSession),
    ) = PcControlBrokerProtocol(
        brokerVersion = "0.8.0",
        accessProvider = {
            PcControlAccess.Enabled(session = session, capabilities = capabilities)
        },
        onConnected = { handshakeCount.incrementAndGet() },
    )

    @Test
    fun reportsTheContractProtocolVersion() {
        assertEquals(PcControlContract.PROTOCOL_VERSION, PcControlBrokerProtocol("0.8.0").protocolVersion())
    }

    @Test
    fun disabledBrokerRejectsWithApprovalRequired() {
        val response = PcControlHelloResponse.decode(PcControlBrokerProtocol("0.8.0").hello(clientInfo()))

        assertEquals(PcControlHandshakeState.REJECTED, response.state)
        assertEquals(0, response.negotiatedProtocol)
        assertEquals(PcControlErrorCodes.APPROVAL_REQUIRED, response.error?.code)
        assertNull(response.session)
        assertTrue(response.capabilities.isEmpty())
    }

    @Test
    fun enabledBrokerConnectsAndIssuesAShortLivedSession() {
        val handshakes = AtomicInteger()
        val response = PcControlHelloResponse.decode(enabledProtocol(handshakes).hello(clientInfo()))

        assertEquals(PcControlHandshakeState.CONNECTED, response.state)
        assertEquals(PcControlContract.PROTOCOL_VERSION, response.negotiatedProtocol)
        assertEquals(session, response.session)
        assertEquals(listOf(localSession), response.capabilities)
        assertEquals(PcControlContract.BROKER_PACKAGE, response.brokerPackage)
        assertEquals(1, handshakes.get())
    }

    @Test
    fun connectedHandshakeIsRecordedWithTheClientVersion() {
        val recorded = mutableListOf<PcControlClientInfo>()
        val protocol = PcControlBrokerProtocol(
            brokerVersion = "0.8.0",
            accessProvider = { PcControlAccess.Enabled(session, listOf(localSession)) },
            onConnected = { recorded += it },
        )

        protocol.hello(clientInfo())

        assertEquals("0.1.0", recorded.single().clientVersion)
        assertEquals(PcControlContract.EXTENSION_PACKAGE, recorded.single().clientPackage)
    }

    @Test
    fun malformedClientInfoIsRejectedWithoutParsingFurther() {
        val response = PcControlHelloResponse.decode(PcControlBrokerProtocol("0.8.0").hello("not a pcc payload"))

        assertEquals(PcControlHandshakeState.REJECTED, response.state)
        assertEquals(PcControlErrorCodes.MALFORMED_PAYLOAD, response.error?.code)
        assertNull(response.session)
    }

    @Test
    fun clientWithoutASupportedVersionIsRejectedAsIncompatible() {
        val response = PcControlHelloResponse.decode(PcControlBrokerProtocol("0.8.0").hello(clientInfo(0)))

        assertEquals(PcControlHandshakeState.INCOMPATIBLE, response.state)
        assertEquals(0, response.negotiatedProtocol)
        assertEquals(PcControlErrorCodes.INCOMPATIBLE_PROTOCOL, response.error?.code)
        assertEquals(PcControlContract.MIN_PROTOCOL_VERSION, response.minimumProtocol)
        assertEquals(PcControlContract.MAX_PROTOCOL_VERSION, response.maximumProtocol)
    }

    @Test
    fun newerClientNegotiatesDownToTheBrokerMaximum() {
        val response = PcControlHelloResponse.decode(
            enabledProtocol().hello(clientInfo(PcControlContract.MAX_PROTOCOL_VERSION + 1)),
        )

        assertEquals(PcControlHandshakeState.CONNECTED, response.state)
        assertEquals(PcControlContract.MAX_PROTOCOL_VERSION, response.negotiatedProtocol)
    }

    @Test
    fun clientInfoWithUnknownFieldsStillConnects() {
        val response = PcControlHelloResponse.decode(
            enabledProtocol().hello("${clientInfo()}\nfutureClientHint=value"),
        )

        assertEquals(PcControlHandshakeState.CONNECTED, response.state)
    }

    @Test
    fun capabilitiesAreEmptyWhileDisabled() {
        val decoded = PcControlCapabilities.decode(PcControlBrokerProtocol("0.8.0").capabilities())

        assertEquals(PcControlContract.PROTOCOL_VERSION, decoded.protocolVersion)
        assertTrue(decoded.capabilities.isEmpty())
    }

    @Test
    fun capabilitiesExposeOnlyGrantedCapabilitiesWhileEnabled() {
        val revoked = PcControlCapability("files.read", PcControlContract.PROTOCOL_VERSION, granted = false)
        val decoded = PcControlCapabilities.decode(
            enabledProtocol(capabilities = listOf(localSession, revoked)).capabilities(),
        )

        assertEquals(listOf(localSession), decoded.capabilities)
        assertFalse(decoded.capabilities.any { it.id == "files.read" })
    }

    @Test
    fun noCapabilityExposesFilesLogsOrShell() {
        val decoded = PcControlCapabilities.decode(enabledProtocol().capabilities())

        decoded.capabilities.forEach { capability ->
            assertEquals(PcControlCapabilityIds.LOCAL_SESSION, capability.id)
        }
    }
}
