package top.linkora.mobile.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import top.linkora.module.contract.ContractErrorEnvelope
import top.linkora.module.contract.ILinkoraGenericRuntime
import top.linkora.module.contract.ILinkoraRuntimeListener
import top.linkora.module.contract.LinkoraErrorCode
import top.linkora.module.contract.LinkoraModularContract
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages a Binder connection from Linkora Core to a single Generic Runtime APK
 * (`ILinkoraGenericRuntime`), handling protocol negotiation, verb calls, log
 * streaming, and one-way runtime event callbacks.
 */
class RuntimeConnection(
    private val context: Context,
    val runtime: DiscoveredGenericRuntime,
    private val onEvent: (type: String, payloadJson: String) -> Unit = { _, _ -> },
) : Closeable {

    private val appContext = context.applicationContext
    private val binderRef = AtomicReference<ILinkoraGenericRuntime?>(null)
    @Volatile
    private var bound = false

    private val listener = object : ILinkoraRuntimeListener.Stub() {
        override fun onEvent(type: String?, payloadJson: String?) {
            if (type != null) {
                this@RuntimeConnection.onEvent(type, payloadJson.orEmpty())
            }
        }
    }

    private var activeConnection: ServiceConnection? = null

    fun ensureConnected(timeoutMs: Long = 6_000L): ILinkoraGenericRuntime {
        binderRef.get()?.takeIf { it.asBinder().isBinderAlive }?.let { return it }

        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val iface = service?.let { ILinkoraGenericRuntime.Stub.asInterface(it) }
                binderRef.set(iface)
                runCatching { iface?.setListener(listener) }
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                binderRef.set(null)
            }

            override fun onBindingDied(name: ComponentName?) {
                binderRef.set(null)
            }
        }

        val intent = Intent(LinkoraModularContract.GENERIC_RUNTIME_ACTION).apply {
            component = runtime.componentName
        }
        var didBind = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        if (!didBind) {
            // OEM AutoStart Limit workaround (TECNO HiOS, MIUI, ColorOS, etc.):
            // briefly launch the SDK's transparent activation trampoline to wake the process, then retry bind.
            runCatching {
                val wakeIntent = Intent("top.linkora.runtime.v3.ACTIVATE").apply {
                    setPackage(runtime.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
                appContext.startActivity(wakeIntent)
                Thread.sleep(450L)
            }
            didBind = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        }
        if (!didBind) {
            throw IllegalStateException("Android refused to bind ${runtime.packageName}/${runtime.serviceName}. Check battery/AutoStart settings.")
        }
        bound = true
        activeConnection = conn

        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            close()
            throw IllegalStateException("Timed out binding runtime ${runtime.descriptor.name}.")
        }

        val iface = binderRef.get()
            ?: throw IllegalStateException("Runtime ${runtime.descriptor.name} connected with null Binder.")
        val proto = iface.protocolVersion()
        if (proto < LinkoraModularContract.PROTOCOL_VERSION) {
            close()
            throw IllegalStateException("Unsupported runtime protocol version $proto for ${runtime.descriptor.id}.")
        }
        return iface
    }

    fun call(verb: String, requestJson: String = "{}"): String =
        try {
            ensureConnected().call(verb, requestJson)
        } catch (err: Exception) {
            ContractErrorEnvelope.encode(
                LinkoraErrorCode.RuntimeFailed,
                err.message ?: "Binder call '$verb' failed.",
            )
        }

    fun openLogStream(sessionId: String? = null): ParcelFileDescriptor? =
        runCatching { ensureConnected().openLogStream(sessionId) }.getOrNull()

    override fun close() {
        val iface = binderRef.getAndSet(null)
        runCatching { iface?.setListener(null) }
        val conn = activeConnection
        activeConnection = null
        if (bound && conn != null) {
            bound = false
            runCatching { appContext.unbindService(conn) }
        }
    }
}
