package top.linkora.extension.pccontrol

/**
 * What the LAN service must do with one start command.
 *
 * The service used to treat any start as activation, so a redelivered intent or
 * a restart after a revoke could re-arm the listener on its own. Now only the
 * explicit, signature-protected start action may activate; a start with no
 * action may keep an already-activated listener alive but never create one, and
 * an explicit stop always wins. The broker handshake still has the final say:
 * [PcControlLanService] retires activation when the phone approves no session.
 *
 * Pure of Android types so the rule is unit testable.
 */
object PcControlLanResume {
    const val RESUME = "resume"
    const val IGNORE = "ignore"
    const val STOP = "stop"

    fun decide(action: String?, activated: Boolean, startAction: String, stopAction: String): String =
        when (action) {
            stopAction -> STOP
            startAction -> RESUME
            // A redelivered intent or a system restart carries no action.
            null, "" -> if (activated) RESUME else STOP
            else -> IGNORE
        }
}
