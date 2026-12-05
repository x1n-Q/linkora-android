package top.linkora.extension.pccontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class PcControlActivationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val decision = PcControlActivation.decide(
            action = intent.action,
            expectedAction = BuildConfig.PC_CONTROL_ACTIVATION_ACTION,
            enabled = intent.getBooleanExtra(PcControlActivation.EXTRA_ENABLED, false),
        )
        Log.i(TAG, "Activation broadcast action=${intent.action} decision=$decision")
        val store = PcControlSessionStore(context)
        when (decision) {
            is PcControlActivation.Decision.Ignore -> Unit
            is PcControlActivation.Decision.Activate -> {
                store.setActivated(true)
                PcControlSyncJobService.schedule(context, runNow = true)
                runCatching { PcControlLanService.start(context) }
                    .onFailure { Log.w(TAG, "LAN listener could not start: ${it.message}") }
                Log.i(TAG, "Activated; job 7201 scheduled, LAN listener requested")
            }
            is PcControlActivation.Decision.Deactivate -> {
                store.setActivated(false)
                PcControlSyncJobService.cancel(context)
                runCatching { PcControlLanService.stop(context) }
                    .onFailure { Log.w(TAG, "LAN listener stop failed: ${it.message}") }
                Log.i(TAG, "Deactivated; session cleared, listener stopped, jobs cancelled")
            }
        }
    }

    companion object {
        const val EXTRA_ENABLED = PcControlActivation.EXTRA_ENABLED
        private const val TAG = "PcControlExtension"
    }
}
