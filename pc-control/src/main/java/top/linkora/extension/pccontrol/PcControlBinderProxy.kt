package top.linkora.extension.pccontrol

import android.os.DeadObjectException
import android.os.RemoteException
import top.linkora.pccontrol.contract.IPcControlBroker

/** Adapts the AIDL proxy into the transport the handshake understands. */
class PcControlBinderProxy(
    private val broker: IPcControlBroker,
) : PcControlBrokerTransport {
    override fun isAlive(): Boolean = broker.asBinder().isBinderAlive

    override fun protocolVersion(): Int = call { broker.protocolVersion() }

    override fun hello(clientInfo: String): String = call { broker.hello(clientInfo) ?: "" }

    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (dead: DeadObjectException) {
        throw PcControlTransportException(PcControlTransportException.Kind.DISCONNECTED, dead)
    } catch (remote: RemoteException) {
        throw PcControlTransportException(PcControlTransportException.Kind.UNAVAILABLE, remote)
    }
}
