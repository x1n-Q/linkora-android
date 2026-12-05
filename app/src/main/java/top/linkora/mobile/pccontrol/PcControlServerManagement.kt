package top.linkora.mobile.pccontrol

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.os.Build
import top.linkora.mobile.mariadb.MariaDbRuntimeService
import top.linkora.mobile.mariadb.MariaDbRuntimeStatus
import top.linkora.mobile.node.NodeRuntimeService
import top.linkora.mobile.php.PhpRuntimeService
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectServerService
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks
import top.linkora.pccontrol.contract.transport.PcControlManagement
import top.linkora.pccontrol.contract.transport.PcControlManagementOutcome

/** Typed runtime calls the dispatcher may make; a fake implements it in tests. */
interface PcControlRuntimeControl {
    fun activeKind(): ProjectKind
    fun startServer(kind: ProjectKind)
    fun stopServer(kind: ProjectKind)
    fun restartServer(kind: ProjectKind)
    fun startDatabase()
    fun stopDatabase()
    fun databaseRunning(): Boolean

    /** The reason MariaDB cannot be started on this phone, or null when it can. */
    fun databaseUnavailableReason(): String? = null
}

/** Raised by the gateway when Android itself refuses to start a service. */
class PcControlServerBlockedException(message: String) : Exception(message)

/**
 * Maps the allow-listed management commands onto the app's own typed service
 * calls. There is no command name, path, process or file from the PC here: the
 * command id is one of the contract's fixed values, and everything else comes
 * from the phone's active project.
 */
class PcControlManagementDispatcher(private val control: PcControlRuntimeControl) {
    fun manage(commandId: String): PcControlManagementOutcome = try {
        when (commandId) {
            PcControlManagement.SERVER_START -> serverStart()
            PcControlManagement.SERVER_STOP -> serverStop()
            PcControlManagement.SERVER_RESTART -> serverRestart()
            PcControlManagement.DATABASE_START -> databaseStart()
            PcControlManagement.DATABASE_STOP -> databaseStop()
            else -> PcControlManagementOutcome.unavailable("Unknown management command.")
        }
    } catch (error: PcControlServerBlockedException) {
        PcControlManagementOutcome.unavailable(
            error.message ?: BLOCKED_MESSAGE,
        )
    } catch (error: Exception) {
        PcControlManagementOutcome.unavailable(
            error.message?.takeIf { it.isNotBlank() } ?: "The phone refused the command.",
        )
    }

    private fun serverStart(): PcControlManagementOutcome {
        val kind = control.activeKind()
        control.startServer(kind)
        return PcControlManagementOutcome(true, kind.id, "Start requested for the ${kind.id} server.")
    }

    private fun serverStop(): PcControlManagementOutcome {
        val kind = control.activeKind()
        control.stopServer(kind)
        return PcControlManagementOutcome(true, kind.id, "Stop requested for the ${kind.id} server.")
    }

    private fun serverRestart(): PcControlManagementOutcome {
        val kind = control.activeKind()
        control.restartServer(kind)
        return PcControlManagementOutcome(true, kind.id, "Restart requested for the ${kind.id} server.")
    }

    private fun databaseStart(): PcControlManagementOutcome {
        if (control.databaseRunning()) {
            return PcControlManagementOutcome(true, "database", "MariaDB is already running.")
        }
        // The runtime pack may be missing entirely: say so instead of accepting a
        // start that leaves the runtime in its Error phase.
        control.databaseUnavailableReason()?.let {
            return PcControlManagementOutcome(false, "database", it)
        }
        control.startDatabase()
        return PcControlManagementOutcome(true, "database", "Start requested for MariaDB.")
    }

    private fun databaseStop(): PcControlManagementOutcome {
        if (!control.databaseRunning()) {
            return PcControlManagementOutcome(true, "database", "MariaDB is already stopped.")
        }
        control.stopDatabase()
        return PcControlManagementOutcome(true, "database", "Stop requested for MariaDB.")
    }

    private companion object {
        const val BLOCKED_MESSAGE =
            "Android blocked starting the server while Linkora was in the background. " +
                "Open Linkora on the phone and try again."
    }
}

/**
 * Android implementation: each branch is an existing typed service entry point.
 * A foreground-service refusal is reported to the PC as a clear 409 instead of
 * being retried or worked around.
 */
class AndroidPcControlRuntimeControl(context: Context) : PcControlRuntimeControl {
    private val appContext = context.applicationContext
    private val projects = ProjectWorkspaceManager(appContext)

    override fun activeKind(): ProjectKind =
        runCatching { projects.activeKind() }.getOrElse {
            throw IllegalStateException(
                "The phone could not read the active project, so the command was refused.",
            )
        }

    override fun startServer(kind: ProjectKind) = guarded {
        when (kind) {
            ProjectKind.Static -> ProjectServerService.start(appContext)
            ProjectKind.Node -> NodeRuntimeService.start(appContext)
            ProjectKind.Php -> PhpRuntimeService.start(appContext)
        }
    }

    override fun stopServer(kind: ProjectKind) = guarded {
        when (kind) {
            ProjectKind.Static -> ProjectServerService.stop(appContext)
            ProjectKind.Node -> NodeRuntimeService.stop(appContext)
            ProjectKind.Php -> PhpRuntimeService.stop(appContext)
        }
    }

    override fun restartServer(kind: ProjectKind) = guarded {
        when (kind) {
            ProjectKind.Static -> ProjectServerService.restart(appContext)
            ProjectKind.Node -> NodeRuntimeService.restart(appContext)
            ProjectKind.Php -> PhpRuntimeService.restart(appContext)
        }
    }

    override fun startDatabase() {
        try {
            MariaDbRuntimeService.start(appContext)
        } catch (error: Exception) {
            val resolved = blocked(error) ?: error
            throw resolved
        }
    }

    override fun stopDatabase() {
        MariaDbRuntimeService.stop(appContext)
    }

    override fun databaseRunning(): Boolean = MariaDbRuntimeStatus.state.value.isRunning

    override fun databaseUnavailableReason(): String? = runCatching {
        val inspection = RuntimePacks.inspectMariaDb(appContext)
        if (inspection.state == RuntimePackState.Ready) null else inspection.message
    }.getOrElse { "The MariaDB Runtime Pack could not be inspected on this phone." }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            val resolved = blocked(error) ?: error
            throw resolved
        }
    }

    private fun blocked(error: Exception): PcControlServerBlockedException? {
        if (Build.VERSION.SDK_INT < 31) return null
        if (error !is ForegroundServiceStartNotAllowedException) return null
        return PcControlServerBlockedException(
            "Android blocked starting the server while Linkora was in the background. " +
                "Open Linkora on the phone and try again.",
        )
    }
}
