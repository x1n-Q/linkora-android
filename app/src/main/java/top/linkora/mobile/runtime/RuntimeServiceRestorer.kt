package top.linkora.mobile.runtime

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import top.linkora.mobile.mariadb.MariaDbRuntimeService
import top.linkora.mobile.node.NodeRuntimeService
import top.linkora.mobile.pccontrol.PcControlBrokerService
import top.linkora.mobile.pccontrol.PcControlSessionStore
import top.linkora.mobile.php.PhpRuntimeService

/** Restores services the user left enabled after this app process is recreated. */
object RuntimeServiceRestorer {
    private val restoredInThisProcess = AtomicBoolean(false)

    fun restore(context: Context) {
        if (!restoredInThisProcess.compareAndSet(false, true)) return
        val appContext = context.applicationContext

        if (PcControlSessionStore(appContext).snapshot().enabled) {
            runCatching { PcControlBrokerService.start(appContext) }
        }
        if (MariaDbRuntimeService.wasRequested(appContext)) {
            runCatching { MariaDbRuntimeService.start(appContext) }
        }

        // Node.js and PHP share the project's local port, so only one may be restored.
        when {
            NodeRuntimeService.wasRequested(appContext) ->
                runCatching { NodeRuntimeService.start(appContext) }
            PhpRuntimeService.wasRequested(appContext) ->
                runCatching { PhpRuntimeService.start(appContext) }
        }
    }
}
