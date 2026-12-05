package top.linkora.extension.pccontrol

/**
 * Holds the current connection state and provides the two transitions the
 * binding lifecycle needs. Kept UI-free so unit tests can pin the behaviour
 * for a link that drops after a successful handshake.
 */
class PcControlConnectionTracker(
    initial: PcControlConnectionState = PcControlConnectionState.Disconnected,
) {
    @Volatile
    var state: PcControlConnectionState = initial
        private set

    fun update(next: PcControlConnectionState): PcControlConnectionState {
        state = next
        return state
    }

    fun disconnected(): PcControlConnectionState = update(PcControlConnectionState.Disconnected)
}
