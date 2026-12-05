package top.linkora.extension.pccontrol

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import top.linkora.pccontrol.contract.IPcControlBroker

/**
 * Long-lived binding to the main app's broker for the duration of one listener.
 *
 * The session performs the Phase 2 handshake once, keeps the binder for the
 * listener, and reports a loss immediately so the socket never answers from a
 * stale process. The owning service decides whether to reconnect or retire.
 */
class PcControlBrokerSession(
    context: Context,
    private val onLost: (reason: String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val bindingGuard = PcControlBindingGuard(appContext)
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile
    private var binder: IPcControlBroker? = null

    @Volatile
    private var bound = false

    @Volatile
    private var ready = false

    @Volatile
    private var closed = false

    @Volatile
    var session: top.linkora.pccontrol.contract.PcControlSession? = null
        private set

    private var onReadyCallback: ((PcControlBrokerLink) -> Unit)? = null
    private var onRejectedCallback: ((String) -> Unit)? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (closed) return
            if (!bindingGuard.isTrustedBroker(name)) {
                reject("The bound PC Control service is not signed by the Linkora certificate.")
                return
            }
            val proxy = IPcControlBroker.Stub.asInterface(service)
            binder = proxy
            val link = object : PcControlBrokerLink {
                override fun isAlive(): Boolean = runCatching { proxy.asBinder().isBinderAlive }.getOrDefault(false)

                override fun transport(request: String): String = try {
                    proxy.transport(request) ?: ""
                } catch (error: Exception) {
                    throw PcControlLinkException(error.message ?: "The broker call failed.")
                }

                override fun panel(request: String): String = try {
                    proxy.panel(request) ?: ""
                } catch (error: Exception) {
                    throw PcControlLinkException(error.message ?: "The broker call failed.")
                }

                override fun transportState(state: String): String = try {
                    proxy.transportState(state) ?: ""
                } catch (error: Exception) {
                    throw PcControlLinkException(error.message ?: "The broker call failed.")
                }
            }
            executor.execute {
                val result = PcControlHandshake.perform(
                    PcControlBinderProxy(proxy),
                    PcControlHandshake.clientInfo(
                        clientPackage = appContext.packageName,
                        clientVersion = BuildConfig.VERSION_NAME,
                    ),
                )
                mainHandler.post {
                    if (closed) return@post
                    when (result) {
                        is PcControlConnectionState.Connected -> {
                            ready = true
                            session = result.session
                            onReadyCallback?.invoke(link)
                        }
                        is PcControlConnectionState.Unauthorized,
                        is PcControlConnectionState.ApprovalRequired,
                        is PcControlConnectionState.Incompatible,
                        -> {
                            val reason = describe(result)
                            Log.w(TAG, "Broker handshake rejected: $reason")
                            reject(reason)
                        }
                        else -> {
                            val reason = describe(result)
                            Log.w(TAG, "Broker temporarily unavailable: $reason")
                            onLost(reason)
                        }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            binder = null
            if (!closed) onLost("The Linkora app closed the PC Control broker.")
        }

        override fun onBindingDied(name: ComponentName) {
            binder = null
            if (!closed) onLost("The PC Control broker binding died.")
        }

        override fun onNullBinding(name: ComponentName) {
            if (!closed) onLost("The Linkora app refused to provide the PC Control broker.")
        }
    }

    fun link(): PcControlBrokerLink? {
        val proxy = binder ?: return null
        return object : PcControlBrokerLink {
            override fun isAlive(): Boolean = runCatching { proxy.asBinder().isBinderAlive }.getOrDefault(false)

            override fun transport(request: String): String = try {
                proxy.transport(request) ?: ""
            } catch (error: Exception) {
                throw PcControlLinkException(error.message ?: "The broker call failed.")
            }

            override fun panel(request: String): String = try {
                proxy.panel(request) ?: ""
            } catch (error: Exception) {
                throw PcControlLinkException(error.message ?: "The broker call failed.")
            }

            override fun transportState(state: String): String = try {
                proxy.transportState(state) ?: ""
            } catch (error: Exception) {
                throw PcControlLinkException(error.message ?: "The broker call failed.")
            }
        }
    }

    fun connect(onReady: (PcControlBrokerLink) -> Unit, onRejected: (String) -> Unit) {
        if (bound) return
        closed = false
        onRejectedCallback = onRejected
        onReadyCallback = { link ->
            onReady(link)
            onReadyCallback = null
            onRejectedCallback = null
        }
        val intent = Intent(BuildConfig.PC_CONTROL_BROKER_ACTION).apply {
            setClassName(
                BuildConfig.PC_CONTROL_BROKER_PACKAGE,
                BuildConfig.PC_CONTROL_BROKER_SERVICE_CLASS,
            )
        }
        val started = try {
            appContext.bindService(
                intent,
                connection,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
            )
        } catch (denied: SecurityException) {
            reject(
                denied.message ?: "This extension is not authorized to bind the PC Control broker.",
            )
            return
        }
        bound = started
        if (!started) {
            onLost("The Linkora app is not installed or does not expose the PC Control broker.")
        }
    }

    fun close() {
        closed = true
        if (bound) {
            runCatching { appContext.unbindService(connection) }
        }
        bound = false
        ready = false
        binder = null
        onReadyCallback = null
        onRejectedCallback = null
        executor.shutdownNow()
    }

    private fun reject(reason: String) {
        onReadyCallback = null
        onRejectedCallback?.invoke(reason) ?: onLost(reason)
        onRejectedCallback = null
    }

    private fun describe(state: PcControlConnectionState): String = when (state) {
        is PcControlConnectionState.Incompatible -> state.message
        is PcControlConnectionState.Unauthorized -> state.message
        is PcControlConnectionState.ApprovalRequired -> state.message
        is PcControlConnectionState.Unavailable -> state.message
        PcControlConnectionState.Disconnected -> "The Linkora app is not reachable."
        is PcControlConnectionState.Connected -> ""
    }

    private companion object {
        const val TAG = "PcControlExtension"
    }
}
