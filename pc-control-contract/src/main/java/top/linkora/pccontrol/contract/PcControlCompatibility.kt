package top.linkora.pccontrol.contract

/** Outcome of negotiating the extension's protocol version with a broker. */
data class PcControlNegotiation(
    val compatible: Boolean,
    val negotiatedProtocol: Int,
    val minimumProtocol: Int,
    val maximumProtocol: Int,
)

/**
 * Version negotiation shared by both sides.
 *
 * A client declares the highest protocol version it speaks. The broker answers
 * with the highest version both sides support, never above its own maximum and
 * never below its minimum. A client version of zero or a version whose common
 * range is empty is incompatible and must be rejected with an explicit error.
 */
object PcControlCompatibility {
    fun negotiate(
        clientProtocol: Int,
        brokerMinimum: Int = PcControlContract.MIN_PROTOCOL_VERSION,
        brokerMaximum: Int = PcControlContract.MAX_PROTOCOL_VERSION,
    ): PcControlNegotiation {
        require(brokerMinimum >= 1) { "Broker minimum protocol must be positive." }
        require(brokerMaximum >= brokerMinimum) { "Broker protocol range is invalid." }
        val negotiated = if (clientProtocol >= 1) minOf(clientProtocol, brokerMaximum) else 0
        val compatible = negotiated >= brokerMinimum
        return PcControlNegotiation(
            compatible = compatible,
            negotiatedProtocol = if (compatible) negotiated else 0,
            minimumProtocol = brokerMinimum,
            maximumProtocol = brokerMaximum,
        )
    }
}
