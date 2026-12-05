package top.linkora.pccontrol.contract.transport

/**
 * The complete set of management actions a paired PC may ask for.
 *
 * Every action maps to one fixed typed call inside the app (start/stop/restart
 * of the active project server, start/stop of the bundled MariaDB). There is
 * deliberately no generic "run this" action: the path is the whole request, so
 * nothing from the PC reaches a shell, a file path or a process name.
 */
object PcControlManagement {
    const val SERVER_START = "server.start"
    const val SERVER_STOP = "server.stop"
    const val SERVER_RESTART = "server.restart"
    const val DATABASE_START = "database.start"
    const val DATABASE_STOP = "database.stop"

    data class Command(val id: String, val path: String)

    val COMMANDS = listOf(
        Command(SERVER_START, PcControlPaths.SERVER_START),
        Command(SERVER_STOP, PcControlPaths.SERVER_STOP),
        Command(SERVER_RESTART, PcControlPaths.SERVER_RESTART),
        Command(DATABASE_START, PcControlPaths.DATABASE_START),
        Command(DATABASE_STOP, PcControlPaths.DATABASE_STOP),
    )

    fun forPath(path: String): Command? = COMMANDS.firstOrNull { it.path == path }

    fun forId(id: String): Command? = COMMANDS.firstOrNull { it.id == id }

    /** Sealed reply body. Every field is bounded and redacted before sealing. */
    fun render(
        command: Command,
        outcome: PcControlManagementOutcome,
        nowMs: Long,
        errorCode: String? = null,
    ): String {
        val entries = mutableListOf(
            "action" to PcControlJson.string(command.id),
            "accepted" to PcControlJson.bool(outcome.accepted),
            "runtime" to PcControlJson.string(PcControlRedaction.message(outcome.runtime, 24)),
            "message" to PcControlJson.string(PcControlRedaction.message(outcome.message)),
            "at" to PcControlJson.num(nowMs),
        )
        if (!errorCode.isNullOrBlank()) {
            entries += "error" to PcControlJson.string(PcControlRedaction.message(errorCode, 48))
        }
        return PcControlJson.obj(*entries.toTypedArray())
    }
}

/** What the app reports after attempting one management command. */
data class PcControlManagementOutcome(
    val accepted: Boolean,
    val runtime: String,
    val message: String,
) {
    companion object {
        fun unavailable(reason: String): PcControlManagementOutcome =
            PcControlManagementOutcome(accepted = false, runtime = "none", message = reason)
    }
}
