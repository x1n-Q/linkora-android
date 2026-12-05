package top.linkora.extension.pccontrol

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import top.linkora.pccontrol.contract.IPcControlBroker
import top.linkora.pccontrol.contract.PcControlContract
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Binds explicitly to the main app's PC Control broker, performs the versioned
 * handshake off the main thread and reports one of the six connection states in
 * [PcControlConnectionState].
 *
 * The extension has no UI and no launcher entry. A host process (instrumentation
 * now, a PC-facing transport in a later phase) creates this client, calls
 * [addStateListener], [removeStateListener] or [state].
 */
class PcControlClient(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val bindingGuard = PcControlBindingGuard(appContext)
    private val tracker = PcControlConnectionTracker()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val listeners = mutableListOf<(PcControlConnectionState) -> Unit>()

    private var bound = false

    val state: PcControlConnectionState
        get() = tracker.state

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (!bindingGuard.isTrustedBroker(name)) {
                publish(
                    PcControlConnectionState.Unauthorized(
                        "The bound PC Control service is not signed by the Linkora certificate.",
                    ),
                )
                unbind()
                return
            }
            val proxy = PcControlBinderProxy(IPcControlBroker.Stub.asInterface(service))
            executor.execute {
                val clientInfo = PcControlHandshake.clientInfo(
                    clientPackage = appContext.packageName,
                    clientVersion = BuildConfig.VERSION_NAME,
                )
                val result = PcControlHandshake.perform(proxy, clientInfo)
                publish(
                    if (!proxy.isAlive() && result is PcControlConnectionState.Connected) {
                        PcControlConnectionState.Disconnected
                    } else {
                        result
                    },
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            publish(PcControlConnectionState.Disconnected)
        }

        override fun onBindingDied(name: ComponentName) {
            publish(PcControlConnectionState.Disconnected)
            unbind()
        }

        override fun onNullBinding(name: ComponentName) {
            publish(
                PcControlConnectionState.Unavailable(
                    "The Linkora app refused to provide the PC Control broker.",
                ),
            )
            unbind()
        }
    }

    fun addStateListener(listener: (PcControlConnectionState) -> Unit) {
        synchronized(lock) { listeners += listener }
    }

    fun removeStateListener(listener: (PcControlConnectionState) -> Unit) {
        synchronized(lock) { listeners -= listener }
    }

    fun connect() {
        synchronized(lock) {
            if (bound) return
            bound = true
        }
        val intent = Intent(BuildConfig.PC_CONTROL_BROKER_ACTION).apply {
            setClassName(
                BuildConfig.PC_CONTROL_BROKER_PACKAGE,
                BuildConfig.PC_CONTROL_BROKER_SERVICE_CLASS,
            )
        }
        val started = try {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (denied: SecurityException) {
            synchronized(lock) { bound = false }
            publish(
                PcControlConnectionState.Unauthorized(
                    denied.message ?: "This extension is not authorized to bind the PC Control broker.",
                ),
            )
            return
        }
        if (!started) {
            synchronized(lock) { bound = false }
            publish(
                PcControlConnectionState.Unavailable(
                    "The Linkora app is not installed or does not expose the PC Control broker.",
                ),
            )
        }
    }

    fun disconnect() {
        unbind()
        publish(PcControlConnectionState.Disconnected)
    }

    /**
     * Releases the binding without changing the reported state, so a specific
     * rejection (unauthorized, unavailable) is not overwritten by "disconnected".
     */
    private fun unbind() {
        val wasBound = synchronized(lock) {
            val previous = bound
            bound = false
            previous
        }
        if (wasBound) {
            runCatching { appContext.unbindService(connection) }
        }
    }

    fun close() {
        disconnect()
        executor.shutdown()
        synchronized(lock) { listeners.clear() }
    }

    private fun publish(next: PcControlConnectionState) {
        val accepted = tracker.update(next)
        mainHandler.post {
            val snapshot = synchronized(lock) { listeners.toList() }
            snapshot.forEach { listener -> listener(accepted) }
        }
    }
}
