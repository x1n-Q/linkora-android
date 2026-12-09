package top.linkora.extension.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.pccontrol.contract.transport.PcControlEnvelopeCodec
import top.linkora.pccontrol.contract.transport.PcControlHttpRequest
import top.linkora.pccontrol.contract.transport.PcControlRelay
import top.linkora.pccontrol.contract.transport.PcControlTransport
import top.linkora.pccontrol.contract.transport.PcControlTransportErrors
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class PcControlLanListenerTest {
    private val codec = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER)

    private fun errorBody(code: String): String =
        codec.encode(mapOf("kind" to "error", "error" to code))

    @Test
    fun sessionEndingRepliesCloseTheListener() {
        assertTrue(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.DISABLED)))
        assertTrue(
            PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.EXPIRED_SESSION)),
        )
    }

    @Test
    fun denialForOneClientKeepsTheSocketUp() {
        // An unpaired LAN peer must not be able to shut the listener down.
        assertFalse(
            PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.UNAUTHORIZED)),
        )
        assertFalse(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.MALFORMED)))
        assertFalse(PcControlLanListener.isTerminalReply(errorBody(PcControlTransportErrors.REPLAY)))
        assertFalse(PcControlLanListener.isTerminalReply(""))
        assertFalse(PcControlLanListener.isTerminalReply("not an envelope"))
    }

    @Test
    fun browserRoutesMapOnlyToFixedPhoneEndpoints() {
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.OVERVIEW,
            PcControlLanListener.panelRoute("/api/overview"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.SERVER_RESTART,
            PcControlLanListener.panelRoute("/api/server/restart"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PROJECT_ACTIVATE,
            PcControlLanListener.panelRoute("/api/projects/activate"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PROJECT_RENAME,
            PcControlLanListener.panelRoute("/api/projects/rename"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_ACCOUNT,
            PcControlLanListener.panelRoute("/api/account"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_PUBLISH_CLAIM,
            PcControlLanListener.panelRoute("/api/publish/claim"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_TABLES,
            PcControlLanListener.panelRoute("/api/database/tables"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_TABLE,
            PcControlLanListener.panelRoute("/api/database/table"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_DATABASE_IMPORT,
            PcControlLanListener.panelRoute("/api/database/import"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SQLITE_BACKUPS,
            PcControlLanListener.panelRoute("/api/sqlite/backups"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_V2_RUNTIME_ACTION,
            PcControlLanListener.panelRoute("/api/v2/runtime/action"),
        )
        assertEquals(
            top.linkora.pccontrol.contract.transport.PcControlPaths.PANEL_SNAPSHOT,
            PcControlLanListener.panelRoute("/api/snapshot"),
        )
        assertEquals(null, PcControlLanListener.panelRoute("/api/shell"))
        assertEquals(null, PcControlLanListener.panelRoute("/v1/overview"))
    }

    @Test
    fun dashboardAssetsAreServedByTheAndroidListener() {
        val listener = listener(asset = "<title>Linkora Server Management</title>")
        val response = listener.handle(request("GET", "/"))

        assertEquals(200, response.status)
        assertEquals("text/html; charset=utf-8", response.contentType)
        assertTrue(String(response.body).contains("Linkora Server Management"))
    }

    @Test
    fun dashboardApiUsesTheTrustedPanelBinderMethod() {
        var relayedPath = ""
        val link = object : PcControlBrokerLink {
            override fun isAlive() = true
            override fun transport(request: String) = error("legacy transport must not be used")
            override fun panel(request: String): String {
                relayedPath = PcControlRelay.decodeRequest(request).path
                return PcControlRelay.encodeResponse(200, "{\"hostRole\":\"android-phone\"}")
            }
            override fun transportState(state: String) = ""
        }
        val response = PcControlLanListener(link = { link }).handle(request("GET", "/api/overview"))

        assertEquals(top.linkora.pccontrol.contract.transport.PcControlPaths.OVERVIEW, relayedPath)
        assertEquals(200, response.status)
        assertEquals("application/json; charset=utf-8", response.contentType)
        assertTrue(String(response.body).contains("android-phone"))
    }

    @Test
    fun managementPostRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/server/start"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun databaseTablePreviewRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/database/table"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun databaseImportRequiresThePanelHeader() {
        val response = listener().handle(request("POST", "/api/database/import"))
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun sourceUploadIsForwardedAsAPostToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/projects/file",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun projectActivationIsForwardedAsAPostToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/projects/activate",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"kind\":\"node\"}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun publishRequestRequiresThePanelHeader() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/publish/claim",
                body = "{\"label\":\"demo\",\"poolId\":\"pool\"}",
            ),
        )
        assertEquals(403, response.status)
        assertTrue(String(response.body).contains("panel_origin"))
    }

    @Test
    fun publishRequestIsForwardedToThePhone() {
        val response = listener().handle(
            request(
                method = "POST",
                path = "/api/publish/claim",
                headers = mapOf("x-linkora-panel" to "1"),
                body = "{\"label\":\"demo\",\"poolId\":\"pool\"}",
            ),
        )
        assertEquals(200, response.status)
    }

    @Test
    fun discoveryAnswersAProbeOnTheWildcardSocket() {
        val responder = PcControlDiscoveryResponder(
            port = 47824,
            deviceLabel = "Pixel QA",
            bindPort = 0,
        )
        responder.start()
        try {
            assertTrue(responder.boundPort > 0)
            DatagramSocket().use { probe ->
                probe.soTimeout = 3000
                val request = PcControlTransport.DISCOVERY_REQUEST.toByteArray(Charsets.UTF_8)
                probe.send(
                    DatagramPacket(
                        request,
                        request.size,
                        InetAddress.getLoopbackAddress(),
                        responder.boundPort,
                    ),
                )
                val buffer = ByteArray(128)
                val reply = DatagramPacket(buffer, buffer.size)
                probe.receive(reply)
                val text = String(reply.data, 0, reply.length, Charsets.UTF_8)
                assertTrue(text.startsWith("${PcControlTransport.DISCOVERY_RESPONSE} 47824 "))
                assertTrue(text.endsWith("Pixel QA"))
            }
        } finally {
            responder.stop()
        }
    }

    @Test
    fun discoveryIgnoresAPacketThatIsNotTheProbe() {
        val responder = PcControlDiscoveryResponder(
            port = 47824,
            deviceLabel = "Pixel QA",
            bindPort = 0,
        )
        responder.start()
        try {
            DatagramSocket().use { probe ->
                probe.soTimeout = 600
                val junk = "hello".toByteArray(Charsets.UTF_8)
                probe.send(
                    DatagramPacket(
                        junk,
                        junk.size,
                        InetAddress.getLoopbackAddress(),
                        responder.boundPort,
                    ),
                )
                val buffer = ByteArray(128)
                val reply = DatagramPacket(buffer, buffer.size)
                var answered = true
                try {
                    probe.receive(reply)
                } catch (_: SocketTimeoutException) {
                    answered = false
                }
                assertFalse("a stray datagram must not be answered", answered)
            }
        } finally {
            responder.stop()
        }
    }

    @Test
    fun aStopAfterListeningIsStillReportedToTheApp() {
        // Expiry, deactivation and ACTION_STOP close the socket themselves, so the
        // app would keep showing "listening" unless the stop is reported.
        assertTrue(shouldReportStop(PcControlLanState.LISTENING))
        assertTrue(shouldReportStop(null))
    }

    @Test
    fun anAlreadyStoppedOrDefaultedListenerIsNotReportedTwice() {
        assertFalse(shouldReportStop(PcControlLanState.STOPPED))
        assertFalse("a failure the operator must still see is not overwritten", shouldReportStop(PcControlLanState.ERROR))
    }

    @Test
    fun aRestartWithoutAnExplicitStartNeverListens() {
        // Device finding 2026-12-03: after revoking the PC the listener came
        // back, so a restart or redelivered intent must not count as activation.
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide(null, activated = false, ACTION_START, ACTION_STOP),
        )
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide("", activated = false, ACTION_START, ACTION_STOP),
        )
        assertEquals(
            PcControlLanResume.RESUME,
            PcControlLanResume.decide(null, activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anExplicitStopBeatsEveryResumeRequest() {
        for (activated in listOf(true, false)) {
            assertEquals(
                PcControlLanResume.STOP,
                PcControlLanResume.decide(ACTION_STOP, activated, ACTION_START, ACTION_STOP),
            )
        }
        assertEquals(
            PcControlLanResume.STOP,
            PcControlLanResume.decide(ACTION_STOP, activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anExplicitStartFromTheTrustedAppStillActivates() {
        assertEquals(
            PcControlLanResume.RESUME,
            PcControlLanResume.decide(ACTION_START, activated = false, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun anUnknownStartActionNeverListens() {
        assertEquals(
            PcControlLanResume.IGNORE,
            PcControlLanResume.decide("com.example.OTHER", activated = true, ACTION_START, ACTION_STOP),
        )
    }

    @Test
    fun brokerReconnectBackoffStartsFastAndStopsGrowing() {
        assertEquals(1_000L, PcControlReconnectPolicy.delayMs(0))
        assertEquals(2_000L, PcControlReconnectPolicy.delayMs(1))
        assertEquals(16_000L, PcControlReconnectPolicy.delayMs(4))
        assertEquals(30_000L, PcControlReconnectPolicy.delayMs(5))
        assertEquals(30_000L, PcControlReconnectPolicy.delayMs(50))
    }

    private companion object {
        const val ACTION_START = PcControlLanService.ACTION_START
        const val ACTION_STOP = PcControlLanService.ACTION_STOP

        fun request(
            method: String,
            path: String,
            headers: Map<String, String> = emptyMap(),
            body: String = "",
        ) = PcControlHttpRequest(
            method = method,
            path = path,
            query = emptyMap(),
            headers = headers,
            body = body,
            remoteAddress = "192.168.1.10",
        )

        fun listener(asset: String? = null): PcControlLanListener {
            val link = object : PcControlBrokerLink {
                override fun isAlive() = true
                override fun transport(request: String) = ""
                override fun panel(request: String) = PcControlRelay.encodeResponse(200, "{}")
                override fun transportState(state: String) = ""
            }
            return PcControlLanListener(
                link = { link },
                assetLoader = { asset?.toByteArray() },
            )
        }
    }
}
