package top.linkora.extension.pccontrol

/**
 * Pure decision core of [PcControlActivationReceiver], kept free of Android
 * types so activation handling can be unit tested on the JVM.
 */
object PcControlActivation {
    const val EXTRA_ENABLED = "enabled"

    /** What the receiver must do for one activation message. */
    sealed interface Decision {
        data class Activate(val reason: String) : Decision
        data class Deactivate(val reason: String) : Decision
        data class Ignore(val reason: String) : Decision
    }

    /**
     * An activation message is only honoured when its action matches the
     * contract action; anything else is ignored rather than guessed.
     */
    fun decide(action: String?, expectedAction: String, enabled: Boolean): Decision = when {
        action != expectedAction -> Decision.Ignore("unexpected action $action")
        enabled -> Decision.Activate("activation requested")
        else -> Decision.Deactivate("deactivation requested")
    }
}
