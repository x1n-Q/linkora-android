package top.linkora.extension.pccontrol

import android.app.Activity
import android.os.Bundle
import android.util.Log

/**
 * Signature-protected, no-display entry point for user-initiated activation.
 *
 * Android 12 and some OEM builds reject a foreground-service start performed
 * inside a background broadcast receiver. Entering through this activity
 * gives the extension a foreground launch window without presenting UI.
 */
class PcControlActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            when (intent?.action) {
                PcControlLanService.ACTION_START -> PcControlLanService.start(this)
                PcControlLanService.ACTION_STOP -> PcControlLanService.stop(this)
                PcControlLanService.ACTION_ROTATE_TLS -> PcControlLanService.rotateTls(this)
                PcControlLanService.ACTION_APPLY_TRANSPORT_MODE -> PcControlLanService.applyTransportMode(
                    this,
                    intent.getBooleanExtra(PcControlLanService.EXTRA_USE_HTTPS, true),
                )
                else -> Log.w(TAG, "Ignored unknown activation action=${intent?.action}")
            }
        }.onFailure {
            Log.w(TAG, "PC Control activation failed: ${it.message}")
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private companion object {
        const val TAG = "PcControlExtension"
    }
}
