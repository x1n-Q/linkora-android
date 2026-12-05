package top.linkora.mobile.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.project.ProjectKind
import top.linkora.pccontrol.contract.transport.PcControlManagement

class PcControlManagementDispatcherTest {
    private class FakeControl : PcControlRuntimeControl {
        var kind = ProjectKind.Node
        var kindFailure: Exception? = null
        val calls = ArrayList<String>()
        var dbRunning = false
        var dbUnavailable: String? = null
        var failure: Exception? = null

        override fun activeKind(): ProjectKind = kindFailure?.let { throw it } ?: kind

        override fun startServer(kind: ProjectKind) = record("start:${kind.id}")
        override fun stopServer(kind: ProjectKind) = record("stop:${kind.id}")
        override fun restartServer(kind: ProjectKind) = record("restart:${kind.id}")
        override fun startDatabase() = record("db:start")
        override fun stopDatabase() = record("db:stop")
        override fun databaseRunning(): Boolean = dbRunning
        override fun databaseUnavailableReason(): String? = dbUnavailable

        private fun record(call: String) {
            failure?.let { throw it }
            calls += call
        }
    }

    @Test
    fun `server commands act on the active project kind only`() {
        val control = FakeControl()
        val dispatcher = PcControlManagementDispatcher(control)

        val start = dispatcher.manage(PcControlManagement.SERVER_START)
        control.kind = ProjectKind.Php
        val stop = dispatcher.manage(PcControlManagement.SERVER_STOP)
        control.kind = ProjectKind.Static
        val restart = dispatcher.manage(PcControlManagement.SERVER_RESTART)

        assertTrue(start.accepted)
        assertEquals("node", start.runtime)
        assertTrue(stop.accepted)
        assertEquals("php", stop.runtime)
        assertTrue(restart.accepted)
        assertEquals("static", restart.runtime)
        assertEquals(listOf("start:node", "stop:php", "restart:static"), control.calls)
    }

    @Test
    fun `unknown commands never reach a runtime`() {
        val control = FakeControl()
        val dispatcher = PcControlManagementDispatcher(control)
        for (command in listOf("shell.run", "server.install", "", "database.drop")) {
            val outcome = dispatcher.manage(command)
            assertFalse(outcome.accepted)
            assertEquals("none", outcome.runtime)
        }
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun `database commands skip a redundant start or stop`() {
        val control = FakeControl()
        val dispatcher = PcControlManagementDispatcher(control)

        val alreadyStopped = dispatcher.manage(PcControlManagement.DATABASE_STOP)
        assertTrue(alreadyStopped.accepted)
        assertTrue(control.calls.isEmpty())

        control.dbRunning = true
        val alreadyRunning = dispatcher.manage(PcControlManagement.DATABASE_START)
        assertTrue(alreadyRunning.accepted)
        assertTrue(control.calls.isEmpty())

        val stop = dispatcher.manage(PcControlManagement.DATABASE_STOP)
        assertTrue(stop.accepted)
        assertEquals("database", stop.runtime)
        assertEquals(listOf("db:stop"), control.calls)
    }

    @Test
    fun `a runtime exception becomes a readable refusal`() {
        val control = FakeControl()
        control.failure = IllegalStateException("The node runtime is not installed.")
        val outcome = PcControlManagementDispatcher(control).manage(PcControlManagement.SERVER_START)
        assertFalse(outcome.accepted)
        assertEquals("none", outcome.runtime)
        assertTrue(outcome.message.contains("not installed"))
    }

    @Test
    fun `an android foreground refusal is explained to the PC`() {
        val control = FakeControl()
        control.failure = PcControlServerBlockedException(
            "Android blocked starting the server while Linkora was in the background. " +
                "Open Linkora on the phone and try again.",
        )
        val outcome = PcControlManagementDispatcher(control).manage(PcControlManagement.SERVER_RESTART)
        assertFalse(outcome.accepted)
        assertTrue(outcome.message.contains("background"))
    }

    @Test
    fun `an unreadable active project is refused, never guessed as static`() {
        val control = FakeControl()
        control.kindFailure = IllegalStateException(
            "The phone could not read the active project, so the command was refused.",
        )
        val dispatcher = PcControlManagementDispatcher(control)
        for (command in listOf(
            PcControlManagement.SERVER_START,
            PcControlManagement.SERVER_STOP,
            PcControlManagement.SERVER_RESTART,
        )) {
            val outcome = dispatcher.manage(command)
            assertFalse("$command must be refused", outcome.accepted)
            assertEquals("none", outcome.runtime)
            assertTrue(outcome.message.contains("could not read the active project"))
        }
        assertTrue("no runtime service was started or stopped", control.calls.isEmpty())
    }

    @Test
    fun `a database start the phone cannot serve is refused with its real reason`() {
        val control = FakeControl()
        control.dbUnavailable = "MariaDB Runtime Pack is not installed."
        val outcome = PcControlManagementDispatcher(control)
            .manage(PcControlManagement.DATABASE_START)

        assertFalse("an unavailable runtime must not be accepted", outcome.accepted)
        assertEquals("database", outcome.runtime)
        assertTrue(outcome.message.contains("MariaDB Runtime Pack is not installed"))
        assertTrue("no runtime service was started", control.calls.isEmpty())
    }
}
