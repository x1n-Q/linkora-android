package top.linkora.mobile.pccontrol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlReactivationTest {
    private val now = 1_800_000_000_000L

    private fun decide(
        enabled: Boolean = true,
        expiresAt: Long? = now + 3_600_000L,
        listenerState: String = "stopped",
        listenerUpdatedAt: Long = now - 60_000L,
        lastAttemptAt: Long = 0L,
        at: Long = now,
    ) = PcControlReactivation.shouldReactivate(
        enabled = enabled,
        sessionExpiresAtEpochMs = expiresAt,
        listenerState = listenerState,
        listenerUpdatedAtEpochMs = listenerUpdatedAt,
        nowEpochMs = at,
        lastAttemptAtEpochMs = lastAttemptAt,
    )

    @Test
    fun `a stopped listener with an approved session is re-asserted`() {
        assertTrue(decide())
    }

    @Test
    fun `disabled access is never re-asserted`() {
        assertFalse(decide(enabled = false))
    }

    @Test
    fun `a missing or expired session is never re-asserted`() {
        assertFalse(decide(expiresAt = null))
        assertFalse(decide(expiresAt = now))
        assertFalse(decide(expiresAt = now - 1))
    }

    @Test
    fun `a fresh listening state is left alone`() {
        assertFalse(decide(listenerState = "listening", listenerUpdatedAt = now - 30_000L))
    }

    @Test
    fun `a listening state older than the freshness window is re-asserted`() {
        assertTrue(
            decide(
                listenerState = "listening",
                listenerUpdatedAt = now - PcControlReactivation.FRESHNESS_MS,
            ),
        )
    }

    @Test
    fun `retries are throttled`() {
        assertFalse(decide(lastAttemptAt = now - PcControlReactivation.RETRY_INTERVAL_MS + 1))
        assertTrue(decide(lastAttemptAt = now - PcControlReactivation.RETRY_INTERVAL_MS))
    }

    private fun present(
        reportedState: String = "listening",
        reportedReason: String = "",
        enabled: Boolean = true,
        expiresAt: Long? = now + 3_600_000L,
        at: Long = now,
    ) = PcControlListenerPresentation.present(
        reportedState = reportedState,
        reportedReason = reportedReason,
        enabled = enabled,
        sessionExpiresAtEpochMs = expiresAt,
        nowEpochMs = at,
    )

    @Test
    fun `a live session keeps the reported listener state`() {
        val view = present()
        assertTrue(view.state == "listening")
        assertTrue("the extension's own reason is kept", view.reason.isEmpty())
    }

    @Test
    fun `an expired session is never shown as listening`() {
        // The extension may already be gone after expiry, so its last report
        // cannot be trusted to describe the socket.
        for (expiresAt in listOf(now, now - 1L)) {
            val view = present(expiresAt = expiresAt)
            assertTrue(view.state == PcControlListenerPresentation.STOPPED)
            assertTrue(view.reason.contains("expired"))
        }
    }

    @Test
    fun `disabled access is never shown as listening`() {
        val view = present(enabled = false)
        assertTrue(view.state == PcControlListenerPresentation.STOPPED)
        assertTrue(view.reason.contains("off"))
    }

    @Test
    fun `an enabled phone without a session is never shown as listening`() {
        val view = present(expiresAt = null)
        assertTrue(view.state == PcControlListenerPresentation.STOPPED)
        assertTrue(view.reason.contains("No local session"))
    }

    @Test
    fun `removing the last paired pc ends the session`() {
        // Device finding 2026-12-03: "Remove" on the only paired PC left PC
        // access enabled with a live session, so the next screen refresh
        // re-asserted activation and port 47824 came back.
        assertTrue(PcControlRevocation.removeEndsSession(0))
        assertTrue(PcControlRevocation.removeEndsSession(-1))
    }

    @Test
    fun `removing one of several paired pcs keeps the session`() {
        assertFalse(PcControlRevocation.removeEndsSession(1))
        assertFalse(PcControlRevocation.removeEndsSession(2))
    }

    @Test
    fun `absent or untrusted extension never triggers reactivation even when enabled`() {
        assertFalse(
            PcControlReactivation.shouldReactivate(
                enabled = true,
                sessionExpiresAtEpochMs = now + 3_600_000L,
                listenerState = "stopped",
                listenerUpdatedAtEpochMs = now - 60_000L,
                nowEpochMs = now,
                lastAttemptAtEpochMs = 0L,
                extensionTrusted = false,
            ),
        )
    }

    @Test
    fun `project workspace packages remain decoupled from pc control bridge`() {
        val declared = Class.forName("top.linkora.mobile.project.ProjectWorkspaceViewModel")
            .declaredMethods
            .map { it.name }
        assertTrue(declared.isNotEmpty())
        val fields = Class.forName("top.linkora.mobile.project.ProjectWorkspaceViewModel")
            .declaredFields
            .map { it.type.name }
        assertFalse(fields.any { "pccontrol" in it.lowercase() })
    }
}
