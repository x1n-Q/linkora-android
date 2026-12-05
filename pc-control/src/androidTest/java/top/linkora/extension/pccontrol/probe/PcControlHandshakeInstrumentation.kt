package top.linkora.extension.pccontrol.probe

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import top.linkora.extension.pccontrol.PcControlClient
import top.linkora.extension.pccontrol.PcControlConnectionState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs the real extension handshake against the installed main app and reports
 * the resulting state to `adb shell am instrument -w`.
 *
 * The probe is part of the debug test APK only; the extension itself exposes no
 * activity, receiver or service that adb could start.
 */
class PcControlHandshakeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        Thread({
            val client = PcControlClient(targetContext)
            val completed = CountDownLatch(1)
            var state: PcControlConnectionState? = null
            client.addStateListener { next ->
                state = next
                if (next !is PcControlConnectionState.Disconnected) completed.countDown()
            }
            try {
                client.connect()
                if (!completed.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    state = PcControlConnectionState.Unavailable("The handshake timed out.")
                }
                val description = describe(state)
                Log.i(TAG, "handshake result: $description")
                val result = Bundle().apply {
                    putString("state", description)
                }
                finish(if (state is PcControlConnectionState.Connected) 0 else 1, result)
            } catch (error: Throwable) {
                Log.e(TAG, "handshake probe failed", error)
                finish(2, Bundle().apply { putString("state", "probe_error: ${error.javaClass.simpleName}") })
            } finally {
                client.close()
            }
        }, "pc-control-probe").start()
    }

    private fun describe(state: PcControlConnectionState?): String = when (state) {
        null -> "pending"
        is PcControlConnectionState.Connected ->
            "connected protocol=${state.negotiatedProtocol} broker=${state.brokerVersion} " +
                "capabilities=${state.capabilities.size}"
        is PcControlConnectionState.Incompatible ->
            "incompatible brokerProtocol=${state.brokerProtocol} " +
                "supported=${state.supportedProtocols.first}..${state.supportedProtocols.last}"
        is PcControlConnectionState.Unauthorized -> "unauthorized message=${state.message}"
        is PcControlConnectionState.ApprovalRequired -> "approval_required message=${state.message}"
        is PcControlConnectionState.Unavailable -> "unavailable message=${state.message}"
        PcControlConnectionState.Disconnected -> "disconnected"
    }

    private companion object {
        const val TAG = "PcControlProbe"
        const val TIMEOUT_SECONDS = 10L
    }
}
