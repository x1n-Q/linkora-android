package top.linkora.runtime.sdk

import android.app.Activity
import android.os.Bundle

/**
 * Transparent, zero-UI activation trampoline bundled inside `:runtime-sdk`.
 *
 * On OEM Android skins with aggressive AutoStart restrictions (TECNO HiOS,
 * MIUI, ColorOS, FuntouchOS), cold-binding a newly installed runtime APK via
 * `bindService()` can be blocked with `AutoStart Limit` until an Activity in
 * the runtime's package starts its process once. Linkora Core invokes this
 * activity automatically when `bindService()` is refused, waking the runtime
 * process and immediately finishing without flashing any window.
 */
class LinkoraRuntimeActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
