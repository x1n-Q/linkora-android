package top.linkora.extension.pccontrol

/** Narrow view of the broker binder so the handshake can be unit tested. */
interface PcControlBrokerTransport {
    fun isAlive(): Boolean

    fun protocolVersion(): Int

    fun hello(clientInfo: String): String
}

/** Transport failure mapped by the client, kept free of Android exception types. */
class PcControlTransportException(
    val kind: Kind,
    cause: Throwable? = null,
) : Exception(cause?.message ?: "The PC Control broker transport failed.", cause) {
    enum class Kind {
        DISCONNECTED,
        UNAVAILABLE,
    }
}
