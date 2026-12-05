package top.linkora.mobile.pccontrol

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import top.linkora.pccontrol.contract.IPcControlBroker
import top.linkora.pccontrol.contract.PcControlAuthorization

/**
 * Binder surface of the PC Control broker.
 *
 * Authorization happens in [onTransact] before [super.onTransact] reads the
 * caller's parcel, so an unauthorized UID cannot even influence argument
 * unmarshalling. The manifest permission on the service blocks binding first;
 * this check additionally proves UID, package and signing certificate.
 */
class PcControlBroker(
    private val protocol: PcControlBrokerProtocol,
    private val callerInspector: PcControlCallerInspector,
    private val requestTransport: (String) -> String = { "" },
    private val panelTransport: (String) -> String = { "" },
    private val stateTransport: (String) -> String = { "" },
) : IPcControlBroker.Stub() {
    private val brokerSignerDigests: List<String> by lazy { callerInspector.brokerSignerDigests() }

    override fun protocolVersion(): Int = protocol.protocolVersion()

    override fun hello(clientInfo: String?): String = protocol.hello(clientInfo.orEmpty())

    override fun capabilities(): String = protocol.capabilities()

    override fun transport(request: String?): String = requestTransport(request.orEmpty())

    override fun panel(request: String?): String = panelTransport(request.orEmpty())

    override fun transportState(state: String?): String = stateTransport(state.orEmpty())

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code != IBinder.INTERFACE_TRANSACTION) {
            val callerUid = Binder.getCallingUid()
            when (val decision = callerInspector.authorize(callerUid, brokerSignerDigests)) {
                is PcControlAuthorization.Allowed -> Unit
                is PcControlAuthorization.Denied -> {
                    Log.w(TAG, "Denied PC Control caller uid=$callerUid reason=${decision.reason}")
                    throw SecurityException("PC Control broker denied the caller (${decision.reason}).")
                }
            }
        }
        return super.onTransact(code, data, reply, flags)
    }

    private companion object {
        const val TAG = "PcControlBroker"
    }
}
