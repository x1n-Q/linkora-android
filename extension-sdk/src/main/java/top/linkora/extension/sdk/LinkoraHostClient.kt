package top.linkora.extension.sdk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.ILinkoraEventListener
import top.linkora.module.contract.ILinkoraHost
import top.linkora.module.contract.LinkoraModularContract
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class HostHelloResult(
    val ok: Boolean,
    val hostVersion: String,
    val protocolVersion: Int,
    val trustTier: String,
    val grantedCapabilities: Set<String>,
    val supportedMethods: Set<String>,
    val supportedEvents: Set<String>,
)

/**
 * Client library used by official or community extensions to bind Linkora Core's
 * public capability-gated `ILinkoraHost` service (`top.linkora.host.v2.BIND`).
 */
class LinkoraHostClient(
    context: Context,
    private val preferredHostPackages: List<String> = DEFAULT_HOST_PACKAGES,
) : Closeable {

    private val appContext = context.applicationContext
    private val hostRef = AtomicReference<ILinkoraHost?>(null)
    private var connection: ServiceConnection? = null
    @Volatile
    private var bound = false
    @Volatile
    private var lastHello: HostHelloResult? = null

    fun connect(timeoutMs: Long = 5_000L): HostHelloResult {
        val iface = ensureBound(timeoutMs)
        val raw = iface.hello(
            ContractJson.stringify(
                linkedMapOf("packageName" to appContext.packageName),
            ),
        )
        val obj = ContractJson.parseObject(raw)
        @Suppress("UNCHECKED_CAST")
        val granted = (obj["grantedCapabilities"] as? List<Any?>).orEmpty().mapNotNull { it as? String }.toSet()
        @Suppress("UNCHECKED_CAST")
        val methods = (obj["supportedMethods"] as? List<Any?>).orEmpty().mapNotNull { it as? String }.toSet()
        @Suppress("UNCHECKED_CAST")
        val events = (obj["supportedEvents"] as? List<Any?>).orEmpty().mapNotNull { it as? String }.toSet()
        val result = HostHelloResult(
            ok = (obj["ok"] as? Boolean) == true,
            hostVersion = (obj["hostVersion"] as? String).orEmpty(),
            protocolVersion = (obj["protocolVersion"] as? Number)?.toInt() ?: 0,
            trustTier = (obj["trustTier"] as? String).orEmpty(),
            grantedCapabilities = granted,
            supportedMethods = methods,
            supportedEvents = events,
        )
        lastHello = result
        return result
    }

    fun hasCapability(capability: String): Boolean =
        lastHello?.grantedCapabilities?.contains(capability) == true

    fun call(method: String, args: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val iface = ensureBound()
        val raw = iface.call(method, ContractJson.stringify(args))
        return ContractJson.parseObject(raw)
    }

    fun openStream(method: String, args: Map<String, Any?> = emptyMap()): ParcelFileDescriptor? =
        ensureBound().openStream(method, ContractJson.stringify(args))

    fun subscribe(events: Set<String>, onEvent: (type: String, payload: Map<String, Any?>) -> Unit): ILinkoraEventListener {
        val iface = ensureBound()
        val listener = object : ILinkoraEventListener.Stub() {
            override fun onEvent(type: String?, payloadJson: String?) {
                if (type == null) return
                val parsed = runCatching { ContractJson.parseObject(payloadJson.orEmpty()) }.getOrDefault(emptyMap())
                onEvent(type, parsed)
            }
        }
        iface.subscribe(events.joinToString(","), listener)
        return listener
    }

    fun unsubscribe(listener: ILinkoraEventListener) {
        runCatching { hostRef.get()?.unsubscribe(listener) }
    }

    private fun ensureBound(timeoutMs: Long = 5_000L): ILinkoraHost {
        hostRef.get()?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        val component = resolveHostComponent()
            ?: throw IllegalStateException("Linkora Core host service (${LinkoraModularContract.HOST_API_ACTION}) is not installed.")

        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                hostRef.set(service?.let { ILinkoraHost.Stub.asInterface(it) })
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                hostRef.set(null)
            }
        }
        val intent = Intent(LinkoraModularContract.HOST_API_ACTION).apply {
            this.component = component
        }
        if (!appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)) {
            throw IllegalStateException("Android refused to bind Linkora Host API at $component.")
        }
        connection = conn
        bound = true
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            close()
            throw IllegalStateException("Timed out connecting to Linkora Host API.")
        }
        return hostRef.get() ?: throw IllegalStateException("Connected to Linkora Host API with null Binder.")
    }

    @Suppress("DEPRECATION")
    private fun resolveHostComponent(): ComponentName? {
        val pm = appContext.packageManager
        val intent = Intent(LinkoraModularContract.HOST_API_ACTION)
        val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentServices(intent, 0)
        }
        for (preferred in preferredHostPackages) {
            val found = matches.firstOrNull { it.serviceInfo?.packageName == preferred }?.serviceInfo
            if (found != null) return ComponentName(found.packageName, found.name)
        }
        val first = matches.firstOrNull()?.serviceInfo ?: return null
        return ComponentName(first.packageName, first.name)
    }

    override fun close() {
        hostRef.set(null)
        val conn = connection
        connection = null
        if (bound && conn != null) {
            bound = false
            runCatching { appContext.unbindService(conn) }
        }
    }

    companion object {
        val DEFAULT_HOST_PACKAGES = listOf(
            "top.linkora.mobile",
            "top.linkora.mobile.pccontrolqa",
            "top.linkora.mobile.runtimeqa",
            "top.linkora.mobile.debug",
        )
    }
}
