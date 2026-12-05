package top.linkora.extension.pccontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class PcControlBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_USER_UNLOCKED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
            )
        ) return
        if (PcControlSessionStore(context).isActivated()) {
            PcControlSyncJobService.schedule(context, runNow = true)
            runCatching { PcControlLanService.start(context) }
        }
    }
}
