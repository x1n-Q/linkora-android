package top.linkora.mobile.pccontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import top.linkora.mobile.runtime.RuntimeServiceRestorer

/** Restores user-enabled server services after a reboot or an app update. */
class PcControlBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_USER_UNLOCKED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
            )
        ) {
            return
        }
        RuntimeServiceRestorer.restore(context)
    }
}
