package top.linkora.pccontrol.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlMessagesTest {
    private val capability = PcControlCapability(
        id = "projects.status",
        protocolVersion = 1,
        granted = false,
    )

    @Test
    fun clientInfoRoundTripsUnknownFields() {
        val encoded = PcControlClientInfo(
            protocolVersion = 1,
            clientPackage = PcControlContract.EXTENSION_PACKAGE,
            clientVersion = "0.1.0",
        ).encode()

        val decoded = PcControlClientInfo.decode("$encoded\nfutureHint=ignored")

        assertEquals(1, decoded.protocolVersion)
        assertEquals(PcControlContract.EXTENSION_PACKAGE, decoded.clientPackage)
        assertEquals("0.1.0", decoded.clientVersion)
        assertEquals(mapOf("futureHint" to "ignored"), decoded.extras)
    }

    @Test
    fun capabilitiesSerializeInBothDirections() {
        val capabilities = listOf(
            capability,
            PcControlCapability(id = "logs.tail", protocolVersion = 2, granted = true),
        )

        val decoded = PcControlCapabilities.decode(
            PcControlCapabilities(protocolVersion = 1, capabilities = capabilities).encode(),
        )

        assertEquals(capabilities, decoded.capabilities)
    }

    @Test
    fun emptyCapabilitiesSerialize() {
        val decoded = PcControlCapabilities.decode(PcControlCapabilities(protocolVersion = 1).encode())

        assertTrue(decoded.capabilities.isEmpty())
        assertEquals(1, decoded.protocolVersion)
    }

    @Test
    fun helloResponseRoundTrips() {
        val response = PcControlHelloResponse(
            state = PcControlHandshakeState.CONNECTED,
            brokerProtocol = 1,
            negotiatedProtocol = 1,
            minimumProtocol = 1,
            maximumProtocol = 1,
            brokerPackage = PcControlContract.BROKER_PACKAGE,
            brokerVersion = "0.7.0",
            capabilities = listOf(capability),
        )

        assertEquals(response, PcControlHelloResponse.decode(response.encode()))
    }

    @Test
    fun helloResponseKeepsUnknownFields() {
        val payload = PcControlHelloResponse(
            state = PcControlHandshakeState.CONNECTED,
            brokerProtocol = 1,
            negotiatedProtocol = 1,
            minimumProtocol = 1,
            maximumProtocol = 1,
            brokerPackage = PcControlContract.BROKER_PACKAGE,
            brokerVersion = "0.7.0",
        ).encode() + "\nfutureBrokerHint=later"

        val decoded = PcControlHelloResponse.decode(payload)

        assertEquals(PcControlHandshakeState.CONNECTED, decoded.state)
        assertEquals(mapOf("futureBrokerHint" to "later"), decoded.extras)
    }

    @Test
    fun incompatibleResponseCarriesAnExplicitError() {
        val response = PcControlHelloResponse(
            state = PcControlHandshakeState.INCOMPATIBLE,
            brokerProtocol = 1,
            negotiatedProtocol = 0,
            minimumProtocol = 1,
            maximumProtocol = 1,
            brokerPackage = PcControlContract.BROKER_PACKAGE,
            brokerVersion = "0.7.0",
            error = PcControlError(PcControlErrorCodes.INCOMPATIBLE_PROTOCOL, "Unsupported protocol."),
        )

        val decoded = PcControlHelloResponse.decode(response.encode())

        assertEquals(PcControlHandshakeState.INCOMPATIBLE, decoded.state)
        assertEquals(PcControlErrorCodes.INCOMPATIBLE_PROTOCOL, decoded.error?.code)
        assertNull(decoded.capabilities.firstOrNull())
    }

    @Test(expected = PcControlFormatException::class)
    fun helloResponseWithoutStateIsRejected() {
        PcControlHelloResponse.decode(
            "pcc/1\nbrokerProtocol=1\nnegotiatedProtocol=1\nminimumProtocol=1\n" +
                "maximumProtocol=1\nbrokerPackage=top.linkora.mobile\nbrokerVersion=0.7.0",
        )
    }
}
