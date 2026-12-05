package top.linkora.pccontrol.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlCompatibilityTest {
    @Test
    fun matchingProtocolVersionNegotiates() {
        val result = PcControlCompatibility.negotiate(PcControlContract.PROTOCOL_VERSION)

        assertTrue(result.compatible)
        assertEquals(PcControlContract.PROTOCOL_VERSION, result.negotiatedProtocol)
        assertEquals(PcControlContract.MIN_PROTOCOL_VERSION, result.minimumProtocol)
        assertEquals(PcControlContract.MAX_PROTOCOL_VERSION, result.maximumProtocol)
    }

    @Test
    fun newerClientNegotiatesDownToBrokerMaximum() {
        val result = PcControlCompatibility.negotiate(4, brokerMinimum = 1, brokerMaximum = 2)

        assertTrue(result.compatible)
        assertEquals(2, result.negotiatedProtocol)
    }

    @Test
    fun clientBelowBrokerMinimumIsIncompatible() {
        val result = PcControlCompatibility.negotiate(PcControlContract.MIN_PROTOCOL_VERSION - 1)

        assertFalse(result.compatible)
        assertEquals(0, result.negotiatedProtocol)
        assertEquals(PcControlContract.MIN_PROTOCOL_VERSION, result.minimumProtocol)
    }

    @Test
    fun clientAboveBrokerMaximumWithoutOverlapIsIncompatible() {
        val result = PcControlCompatibility.negotiate(3, brokerMinimum = 4, brokerMaximum = 4)

        assertFalse(result.compatible)
        assertEquals(0, result.negotiatedProtocol)
    }

    @Test
    fun negativeClientVersionIsIncompatible() {
        assertFalse(PcControlCompatibility.negotiate(-1).compatible)
    }

    @Test
    fun protocolConstantsCoverTheCurrentVersion() {
        assertTrue(PcControlContract.isSupportedProtocol(PcControlContract.PROTOCOL_VERSION))
        assertEquals(PcControlContract.PROTOCOL_VERSION, PcControlContract.MAX_PROTOCOL_VERSION)
        assertFalse(PcControlContract.isSupportedProtocol(PcControlContract.MAX_PROTOCOL_VERSION + 1))
    }
}
