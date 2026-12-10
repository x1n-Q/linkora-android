package top.linkora.mobile.platform

import android.content.Context

/**
 * Process-wide singleton holder for [GenericRuntimeManager] so Android UI
 * (`GenericRuntimeViewModel`), Extension Host API (`LinkoraHostService`), and
 * PC Server Management (`PcControlModularHandler` / `PcControlReadOnlySource`)
 * all share the same live Binder connections, runtime states, and logs.
 */
object GenericRuntimeHolder {
    @Volatile
    private var instance: GenericRuntimeManager? = null

    fun get(context: Context): GenericRuntimeManager {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: GenericRuntimeManager(context.applicationContext).also {
                it.refreshDiscovery()
                instance = it
            }
        }
    }
}
