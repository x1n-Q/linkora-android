package top.linkora.mobile.pccontrol

/**
 * Decides when opening PC Control should ask the extension to activate again.
 *
 * Activation is normally pushed when the user enables PC access. Two events can
 * still leave the extension without a listener: a replaced extension APK, and a
 * reboot on OEM builds whose auto-start cap drops `MY_PACKAGE_REPLACED` /
 * `BOOT_COMPLETED`. Opening this screen is a foreground user action, so the
 * no-display activation entry point is allowed then. The policy is pure so the
 * retry rules stay testable without Android.
 */
object PcControlReactivation {
    const val FRESHNESS_MS = 10L * 60L * 1000L
    const val RETRY_INTERVAL_MS = 60L * 1000L
    const val LISTENING = "listening"

    fun shouldReactivate(
        enabled: Boolean,
        sessionExpiresAtEpochMs: Long?,
        listenerState: String,
        listenerUpdatedAtEpochMs: Long,
        nowEpochMs: Long,
        lastAttemptAtEpochMs: Long,
        extensionTrusted: Boolean = true,
    ): Boolean {
        if (!enabled || !extensionTrusted) return false
        val expiresAt = sessionExpiresAtEpochMs ?: return false
        if (expiresAt <= nowEpochMs) return false
        val healthy = listenerState == LISTENING &&
            nowEpochMs - listenerUpdatedAtEpochMs < FRESHNESS_MS
        if (healthy) return false
        return nowEpochMs - lastAttemptAtEpochMs >= RETRY_INTERVAL_MS
    }
}

/**
 * When removing a paired PC must also end the local transport session.
 *
 * The Phase 4 device pass found the defect this pins: removing the last paired
 * PC left PC access enabled with a live session, so the screen's own
 * reactivation re-armed the listener and port 47824 came straight back. A phone
 * with no paired PC has nobody to serve, so removal of the last one is a
 * revocation; pairing again starts from an explicit "Allow PC Control".
 *
 * Pure, so the rule is testable without Android.
 */
object PcControlRevocation {
    const val REASON = "last paired PC removed"

    fun removeEndsSession(remainingPairedClients: Int): Boolean =
        remainingPairedClients <= 0
}

/**
 * The listener state the screen is allowed to show as current.
 *
 * A stored "listening" is only true while this phone can still hold a session.
 * Once the session expires, or PC access is turned off, the extension may be
 * gone and cannot report the stop itself, so the last report must not keep
 * claiming a live socket. The policy is pure so the rules stay testable.
 */
object PcControlListenerPresentation {
    const val STOPPED = "stopped"
    const val DISABLED_REASON = "PC access is off, so the local listener is closed."
    const val NO_SESSION_REASON = "No local session is active, so the local listener is closed. " +
        "Turn PC access off and on to create one."
    const val EXPIRED_REASON = "The local session expired, so the local listener closed. " +
        "Turn PC access off and on to start a new one."

    data class View(val state: String, val reason: String)

    fun present(
        reportedState: String,
        reportedReason: String,
        enabled: Boolean,
        sessionExpiresAtEpochMs: Long?,
        nowEpochMs: Long,
    ): View = when {
        !enabled -> View(STOPPED, DISABLED_REASON)
        sessionExpiresAtEpochMs == null -> View(STOPPED, NO_SESSION_REASON)
        sessionExpiresAtEpochMs <= nowEpochMs -> View(STOPPED, EXPIRED_REASON)
        else -> View(reportedState, reportedReason)
    }
}
