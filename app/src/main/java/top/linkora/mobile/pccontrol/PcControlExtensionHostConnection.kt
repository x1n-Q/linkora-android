package top.linkora.mobile.pccontrol

import android.app.PendingIntent
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import top.linkora.mobile.BuildConfig
import top.linkora.pccontrol.contract.IPcControlExtensionHost
import top.linkora.pccontrol.contract.PcControlContract

/**
 * Keeps the optional extension process attached to the main app's foreground
 * broker. A started foreground service alone is not enough on every OEM build;
 * this binding gives Android an explicit process dependency and recreates the
 * listener quickly if the extension is reclaimed.
 */
internal class PcControlExtensionHostConnection(
    context: Context,
    private val isEnabled: () -> Boolean,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var hostBinder: IBinder? = null
    private var host: IPcControlExtensionHost? = null
    private var recoveryIntent: PendingIntent? = null
    private var hasBinding = false
    private var running = false
    private var lastRecoveryAtElapsedMs = 0L

    private val monitor = object : Runnable {
        override fun run() {
            if (!running || !isEnabled()) {
                releaseBinding()
                return
            }
            val binderAlive = hostBinder?.isBinderAlive == true
            val listenerReady = binderAlive && runCatching {
                host?.isListening() == true
            }.getOrDefault(false)
            if (!listenerReady) {
                requestRecovery()
            }
            if (!binderAlive) {
                releaseBinding()
                bindExtension()
            }
            handler.postDelayed(this, HEALTH_CHECK_MS)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            hostBinder = service
            host = IPcControlExtensionHost.Stub.asInterface(service)
            recoveryIntent = runCatching { host?.recoveryIntent() }.getOrNull()
            recoveryIntent?.let {
                appContext.getSystemService(AlarmManager::class.java).cancel(it)
            }
            Log.i(TAG, "Extension listener host connected: $name")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            hostBinder = null
            host = null
            Log.w(TAG, "Extension listener host disconnected: $name")
            requestRecovery()
            scheduleImmediateCheck()
        }

        override fun onBindingDied(name: ComponentName) {
            hostBinder = null
            host = null
            Log.w(TAG, "Extension listener host binding died: $name")
            requestRecovery()
            releaseBinding()
            scheduleImmediateCheck()
        }

        override fun onNullBinding(name: ComponentName) {
            hostBinder = null
            host = null
            Log.w(TAG, "Extension listener host returned a null binding: $name")
            releaseBinding()
            scheduleImmediateCheck()
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(monitor)
        handler.post(monitor)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(monitor)
        releaseBinding()
        recoveryIntent = null
    }

    private fun bindExtension() {
        if (hasBinding || !running || !isEnabled()) return
        val intent = Intent(PcControlContract.EXTENSION_HOST_ACTION).setComponent(
            ComponentName(
                BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
                PcControlContract.EXTENSION_SERVICE_CLASS,
            ),
        )
        hasBinding = runCatching {
            appContext.bindService(
                intent,
                connection,
                Context.BIND_AUTO_CREATE or
                    Context.BIND_IMPORTANT or
                    Context.BIND_ABOVE_CLIENT,
            )
        }.onFailure {
            Log.w(TAG, "Extension listener host could not bind: ${it.message}")
        }.getOrDefault(false)
        if (!hasBinding) {
            Log.w(TAG, "Extension listener host is unavailable")
        }
    }

    private fun releaseBinding() {
        hostBinder = null
        host = null
        if (!hasBinding) return
        runCatching { appContext.unbindService(connection) }
        hasBinding = false
    }

    private fun scheduleImmediateCheck() {
        if (!running) return
        handler.removeCallbacks(monitor)
        handler.postDelayed(monitor, REBIND_DELAY_MS)
    }

    private fun requestRecovery() {
        val pendingIntent = recoveryIntent ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRecoveryAtElapsedMs < RECOVERY_THROTTLE_MS) return
        lastRecoveryAtElapsedMs = now
        runCatching { pendingIntent.send() }
            .onSuccess { Log.i(TAG, "Extension listener recovery requested") }
            .onFailure { Log.w(TAG, "Extension recovery request failed: ${it.message}") }
        runCatching {
            appContext.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                now + RECOVERY_ALARM_DELAY_MS,
                pendingIntent,
            )
        }.onFailure {
            Log.w(TAG, "Extension recovery alarm could not be scheduled: ${it.message}")
        }
    }

    private companion object {
        const val TAG = "PcControlHost"
        const val HEALTH_CHECK_MS = 15_000L
        const val REBIND_DELAY_MS = 2_000L
        const val RECOVERY_THROTTLE_MS = 5_000L
        const val RECOVERY_ALARM_DELAY_MS = 2_000L
    }
}
