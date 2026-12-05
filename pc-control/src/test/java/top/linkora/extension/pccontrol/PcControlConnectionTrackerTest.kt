package top.linkora.extension.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlSession

class PcControlConnectionTrackerTest {
    private val connected = PcControlConnectionState.Connected(
        negotiatedProtocol = 1,
        brokerVersion = "0.7.0",
        capabilities = listOf(PcControlCapability("local_session", 1, granted = true)),
        session = PcControlSession("dGVzdC10b2tlbg", 1_800_000L),
        unknownFields = emptyMap(),
    )

    @Test
    fun startsDisconnected() {
        assertEquals(PcControlConnectionState.Disconnected, PcControlConnectionTracker().state)
    }

    @Test
    fun keepsTheLatestState() {
        val tracker = PcControlConnectionTracker()

        tracker.update(connected)

        assertEquals(connected, tracker.state)
    }

    @Test
    fun disconnectAfterConnectedResetsToDisconnected() {
        val tracker = PcControlConnectionTracker(connected)

        tracker.disconnected()

        assertEquals(PcControlConnectionState.Disconnected, tracker.state)
    }

    @Test
    fun stateMovesFromUnavailableToConnected() {
        val tracker = PcControlConnectionTracker(PcControlConnectionState.Unavailable("not installed"))

        tracker.update(connected)

        assertTrue(tracker.state is PcControlConnectionState.Connected)
    }

    @Test
    fun approvalRequiredIsReportedVerbatim() {
        val tracker = PcControlConnectionTracker()

        tracker.update(PcControlConnectionState.ApprovalRequired("Enable PC Control in Linkora."))

        assertEquals("Enable PC Control in Linkora.", (tracker.state as PcControlConnectionState.ApprovalRequired).message)
    }
}
