package top.linkora.pccontrol.contract.transport

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Chooses the single address the phone listener binds to.
 *
 * Only private, unicast IPv4 addresses are acceptable. Loopback, link-local,
 * multicast and public addresses are rejected, which keeps the listener off
 * the loopback interface (the PC must come over the LAN) and off any address
 * that could be reachable from the internet through carrier NAT assumptions.
 */
object PcControlLanAddress {
    sealed interface Selection {
        data class Available(val address: Inet4Address, val interfaceName: String) : Selection
        data class Unavailable(val reason: String) : Selection
    }

    fun select(interfaces: Iterable<NetworkInterface> = NetworkInterface.getNetworkInterfaces().asSequence().asIterable()): Selection {
        val candidates = mutableListOf<Candidate>()
        for (networkInterface in interfaces) {
            if (!networkInterface.isUp || networkInterface.isLoopback || networkInterface.isVirtual) continue
            for (address in networkInterface.inetAddresses) {
                if (address !is Inet4Address) continue
                if (!address.isSiteLocalAddress) continue
                if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) {
                    continue
                }
                candidates += Candidate(
                    address = address,
                    interfaceName = networkInterface.name,
                    rank = rank(networkInterface.name),
                )
            }
        }
        val best = candidates.minWithOrNull(compareBy<Candidate> { it.rank }.thenBy { it.address.hostAddress })
            ?: return Selection.Unavailable("No private LAN address is available.")
        return Selection.Available(best.address, best.interfaceName)
    }

    private data class Candidate(val address: Inet4Address, val interfaceName: String, val rank: Int)

    private fun rank(name: String): Int = when {
        name.startsWith("wlan") -> 0
        name.startsWith("eth") -> 1
        name.startsWith("ap") || name.startsWith("swlan") -> 2
        else -> 3
    }

    fun isAcceptableBindAddress(address: InetAddress): Boolean =
        address is Inet4Address &&
            !address.isLoopbackAddress &&
            !address.isLinkLocalAddress &&
            !address.isMulticastAddress &&
            !address.isAnyLocalAddress &&
            address.isSiteLocalAddress
}
