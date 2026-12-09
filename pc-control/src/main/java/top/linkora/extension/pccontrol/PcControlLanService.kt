package top.linkora.extension.pccontrol

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.IPcControlExtensionHost
import top.linkora.pccontrol.contract.transport.PcControlRelay
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground owner of the local-only LAN listener.
 *
 * Lifecycle: started by the activation receiver, boot receiver and sync job;
 * stopped only by explicit deactivation or broker revocation. Transient broker
 * and LAN failures reconnect with bounded backoff while the user-visible
 * foreground notification remains active.
 */
class PcControlLanService : Service() {
    private var listener: PcControlLanListener? = null
    private var session: PcControlBrokerSession? = null
    private var discovery: PcControlDiscoveryResponder? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastReportedState: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var connecting = false
    private var reconnectScheduled = false
    private var reconnectAttempt = 0
    private var stopping = false
    private val handler = Handler(Looper.getMainLooper())
    private val hostBinder = object : IPcControlExtensionHost.Stub() {
        override fun recoveryIntent(): PendingIntent = PendingIntent.getForegroundService(
            this@PcControlLanService,
            RECOVERY_REQUEST_CODE,
            Intent(this@PcControlLanService, PcControlLanService::class.java)
                .setAction(ACTION_START),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        override fun isListening(): Boolean = listener?.isListening == true
    }

    private val reconnectBroker = object : Runnable {
        override fun run() {
            reconnectScheduled = false
            if (!stopping && PcControlSessionStore(this@PcControlLanService).isActivated()) {
                startListening()
            }
        }
    }

    private val expiryCheck = object : Runnable {
        override fun run() {
            val store = PcControlSessionStore(this@PcControlLanService)
            if (!store.isActivated()) {
                retire("deactivated")
                return
            }
            // Some vendor power managers release app wake locks when the
            // display sleeps. Restore ours during the existing session pulse.
            acquireKeepAliveLocks()
            val current = store.read()
            if (current == null) {
                renewBrokerSession()
                return
            }
            val remaining = current.expiresAtEpochMs - System.currentTimeMillis()
            if (remaining <= 0L) {
                retire("expired")
            } else {
                listener?.takeIf { it.isListening }?.let {
                    report(
                        PcControlLanState.LISTENING,
                        it.boundAddress,
                        "",
                        it.boundTlsFingerprint,
                        it.boundTransportScheme,
                    )
                }
                handler.postDelayed(this, minOf(remaining, EXPIRY_POLL_MS))
            }
        }
    }

    /** Rotates the app-extension credential without disabling the LAN panel. */
    private fun renewBrokerSession() {
        handler.removeCallbacks(reconnectBroker)
        reconnectScheduled = false
        report(PcControlLanState.STOPPED, "", "Renewing the extension session")
        closeBrokerResources()
        startListening()
    }

    /**
     * Ends local activation and the listener together.
     *
     * A revocation or refused broker handshake means this phone is no longer
     * approved. Leaving the flag set would let a sync or reboot re-arm it.
     */
    private fun retire(reason: String) {
        PcControlSessionStore(this).setActivated(false)
        PcControlSyncJobService.cancel(this)
        stopSelfSafely(reason)
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action != PcControlContract.EXTENSION_HOST_ACTION) return null
        // Reaching this exported service requires Linkora's signature-level
        // permission. The main app binds only while the user's Server
        // Management switch is on, so the binding is also a recovery signal
        // after an OEM reclaims the extension process.
        PcControlSessionStore(this).setActivated(true)
        PcControlSyncJobService.schedule(this, runNow = true)
        stopping = false
        startListening()
        return hostBinder
    }

    override fun onRebind(intent: Intent?) {
        if (intent?.action == PcControlContract.EXTENSION_HOST_ACTION) {
            stopping = false
            startListening()
        }
        super.onRebind(intent)
    }

    override fun onUnbind(intent: Intent?): Boolean = true

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = PcControlSessionStore(this)
        if (intent?.action == ACTION_APPLY_TRANSPORT_MODE) {
            val useHttps = intent.getBooleanExtra(EXTRA_USE_HTTPS, true)
            store.setUseHttps(useHttps)
            Log.i(TAG, "Applied user-selected LAN transport mode useHttps=$useHttps")
            if (store.isActivated()) {
                stopping = false
                startInForeground()
                val activeLink = session?.link()
                if (activeLink != null && activeLink.isAlive()) {
                    openListener(activeLink)
                } else {
                    startListening()
                }
                return START_REDELIVER_INTENT
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ROTATE_TLS) {
            PcControlTlsIdentityStore(this).clear()
            Log.i(TAG, "Cleared persisted LAN TLS identity for certificate rotation.")
            if (store.isActivated()) {
                stopping = false
                startInForeground()
                val activeLink = session?.link()
                if (activeLink != null && activeLink.isAlive()) {
                    openListener(activeLink)
                } else {
                    startListening()
                }
                return START_REDELIVER_INTENT
            }
            return START_NOT_STICKY
        }
        when (
            PcControlLanResume.decide(
                action = intent?.action,
                activated = store.isActivated(),
                startAction = ACTION_START,
                stopAction = ACTION_STOP,
            )
        ) {
            PcControlLanResume.STOP -> {
                store.setActivated(false)
                PcControlSyncJobService.cancel(this)
                stopSelfSafely("stopped")
                return START_NOT_STICKY
            }
            PcControlLanResume.IGNORE -> {
                Log.w(TAG, "Ignored unknown start action=${intent?.action}")
                return if (store.isActivated()) START_STICKY else START_NOT_STICKY
            }
            else -> {
                stopping = false
                store.setActivated(true)
                PcControlSyncJobService.schedule(this, runNow = true)
                startListening()
            }
        }
        return START_REDELIVER_INTENT
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (PcControlSessionStore(this).isActivated()) {
            PcControlSyncJobService.schedule(this, runNow = true)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun startListening() {
        val store = PcControlSessionStore(this)
        if (!store.isActivated()) {
            report(PcControlLanState.STOPPED, "", "Not activated")
            stopSelfSafely("not activated")
            return
        }
        startInForeground()
        acquireKeepAliveLocks()
        registerNetworkCallback()
        handler.removeCallbacks(expiryCheck)

        val currentListener = listener
        if (currentListener?.isListening == true && currentListener.isHttpsActive == store.isUseHttps()) {
            handler.post(expiryCheck)
            report(
                PcControlLanState.LISTENING,
                currentListener.boundAddress,
                "",
                currentListener.boundTlsFingerprint,
                currentListener.boundTransportScheme,
            )
            return
        }
        val activeLink = session?.link()
        if (currentListener?.isListening == true && activeLink != null && activeLink.isAlive()) {
            openListener(activeLink)
            return
        }
        if (connecting) return
        handler.removeCallbacks(reconnectBroker)
        reconnectScheduled = false
        connecting = true
        val nextSession = PcControlBrokerSession(this, onLost = { reason ->
            handler.post {
                scheduleReconnect(reason)
            }
        })
        session = nextSession
        nextSession.connect(
            onReady = { link ->
                connecting = false
                reconnectAttempt = 0
                val approved = nextSession.session
                if (approved == null || approved.expiresAtEpochMs <= System.currentTimeMillis()) {
                    report(PcControlLanState.STOPPED, "", "No approved session")
                    retire("no approved session")
                } else {
                    store.save(approved)
                    handler.post(expiryCheck)
                    openListener(link)
                }
            },
            onRejected = { reason ->
                connecting = false
                report(PcControlLanState.ERROR, "", reason)
                retire("broker refused the extension")
            },
        )
    }

    /** Opens the LAN socket (HTTPS by default, HTTP only when explicitly selected) and publishes the result. */
    private fun openListener(link: PcControlBrokerLink) {
        listener?.stop()
        listener = null
        discovery?.stop()
        discovery = null
        val useHttps = PcControlSessionStore(this).isUseHttps()
        val tlsStore = PcControlTlsIdentityStore(this)
        val nextListener = PcControlLanListener(
            link = { link },
            assetLoader = { path ->
                runCatching { assets.open(path).use { it.readBytes() } }.getOrNull()
            },
            useHttps = useHttps,
            tlsProvider = { address -> tlsStore.loadOrCreate(address) },
            onFatalState = { reason ->
                handler.post {
                    scheduleReconnect(reason)
                }
            },
        )
        val started = nextListener.start()
        if (started is PcControlLanListener.StartResult.Started) {
            listener = nextListener
            discovery = PcControlDiscoveryResponder(
                port = started.port,
                deviceLabel = Build.MODEL ?: "Linkora phone",
            ).also { it.start() }
            report(
                PcControlLanState.LISTENING,
                started.address,
                "",
                started.tlsFingerprint,
                started.transportScheme,
            )
        } else {
            report(
                PcControlLanState.ERROR,
                "",
                (started as PcControlLanListener.StartResult.Failed).reason,
                "",
                if (useHttps) "https" else "http",
            )
            scheduleReconnect("listener failed")
        }
    }

    /** Keeps user activation intact across a reclaimed broker or LAN transition. */
    private fun scheduleReconnect(reason: String) {
        if (stopping) return
        handler.removeCallbacks(expiryCheck)
        report(PcControlLanState.STOPPED, "", reason)
        closeBrokerResources()
        if (!PcControlSessionStore(this).isActivated()) {
            stopSelfSafely("deactivated")
            return
        }
        if (reconnectScheduled) return
        val delay = PcControlReconnectPolicy.delayMs(reconnectAttempt++)
        reconnectScheduled = true
        Log.w(TAG, "LAN listener reconnect in ${delay}ms: $reason")
        handler.postDelayed(reconnectBroker, delay)
    }

    private fun closeBrokerResources() {
        connecting = false
        listener?.stop()
        listener = null
        discovery?.stop()
        discovery = null
        val closingSession = session
        session = null
        closingSession?.close()
    }

    // A Wi-Fi or LAN change moves the private address, so the socket is reopened
    // on the new one. The broker link is reused; only the listener moves.
    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.post { reopenListenerForNetworkChange() }
            }

            override fun onLost(network: Network) {
                handler.post { reopenListenerForNetworkChange() }
            }
        }
        runCatching {
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }.onFailure { Log.w(TAG, "Network callback unavailable: ${it.message}") }
    }

    private fun reopenListenerForNetworkChange() {
        if (!PcControlSessionStore(this).isActivated()) return
        val link = session?.link() ?: return
        if (listener?.isListening != true) return
        Log.i(TAG, "Network changed; reopening the LAN listener.")
        openListener(link)
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        }
        networkCallback = null
    }

    private fun report(
        state: String,
        address: String,
        reason: String,
        tlsFingerprint: String = "",
        transportScheme: String = if (PcControlSessionStore(this).isUseHttps()) "https" else "http",
    ) {
        lastReportedState = state
        val link = session?.link()
        val payload = PcControlRelay.encodeListenerState(
            PcControlRelay.ListenerState(
                state = state,
                address = address,
                reason = reason,
                tlsFingerprint = if (transportScheme == "http") "" else tlsFingerprint,
                transportScheme = transportScheme,
            ),
        )
        PcControlLanStateHolder.publish(
            state,
            address,
            reason,
            if (transportScheme == "http") "" else tlsFingerprint,
            transportScheme,
        )
        if (link == null) {
            // No binder: at least keep the process-local state for debugging.
            Log.i(TAG, "Listener state=$state scheme=$transportScheme address=$address reason=$reason (no broker link)")
            return
        }
        val reply = runCatching { link.transportState(payload) }
            .onFailure { Log.w(TAG, "Listener state could not be reported: ${it.message}") }
            .getOrNull()
        val policy = reply?.let(PcControlRelay::decodeTransportPolicy)
        if (policy != null) {
            val store = PcControlSessionStore(this)
            val currentListener = listener
            val modeMismatch = store.isUseHttps() != policy.useHttps ||
                (currentListener?.isListening == true && currentListener.isHttpsActive != policy.useHttps)
            if (modeMismatch && !stopping) {
                store.setUseHttps(policy.useHttps)
                Log.i(TAG, "Synchronizing LAN listener with main-app policy useHttps=${policy.useHttps}")
                handler.post {
                    val activeLink = session?.link()
                    if (!stopping && store.isActivated() && activeLink != null && activeLink.isAlive()) {
                        openListener(activeLink)
                    }
                }
            }
        }
    }

    private fun stopSelfSafely(reason: String) {
        stopping = true
        handler.removeCallbacks(expiryCheck)
        handler.removeCallbacks(reconnectBroker)
        reconnectScheduled = false
        // Tell the app before the binder link goes away: expiry, deactivation and
        // ACTION_STOP would otherwise leave the stored state on "listening" after
        // this process has already closed the socket.
        if (shouldReportStop(lastReportedState)) {
            report(PcControlLanState.STOPPED, "", reason)
        }
        unregisterNetworkCallback()
        closeBrokerResources()
        releaseKeepAliveLocks()
        Log.i(TAG, "LAN listener stopped: $reason")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(expiryCheck)
        handler.removeCallbacks(reconnectBroker)
        unregisterNetworkCallback()
        closeBrokerResources()
        releaseKeepAliveLocks()
        super.onDestroy()
    }

    // This is an explicitly enabled, notification-backed LAN server. The lock
    // is released on Off, revoke, terminal rejection and service destruction.
    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun acquireKeepAliveLocks() {
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:server-management")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
        if (wifiLock?.isHeld != true) {
            wifiLock = getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:server-management")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
    }

    private fun releaseKeepAliveLocks() {
        wakeLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
        wifiLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
        wakeLock = null
        wifiLock = null
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.listener_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.listener_channel_description)
                setShowBadge(false)
            },
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.listener_title))
            .setContentText(getString(R.string.listener_text))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "PcControlExtension"
        private const val CHANNEL_ID = "pc_control_listener"
        private const val NOTIFICATION_ID = 7301
        private const val RECOVERY_REQUEST_CODE = 7301
        private const val EXPIRY_POLL_MS = 30_000L
        const val ACTION_START = "top.linkora.pccontrol.extension.START_LISTENER"
        const val ACTION_STOP = "top.linkora.pccontrol.extension.STOP_LISTENER"
        const val ACTION_ROTATE_TLS = "top.linkora.pccontrol.extension.ROTATE_TLS"
        const val ACTION_APPLY_TRANSPORT_MODE = "top.linkora.pccontrol.extension.APPLY_TRANSPORT_MODE"
        const val EXTRA_USE_HTTPS = "use_https"

        fun start(context: Context) {
            val intent = Intent(context, PcControlLanService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, PcControlLanService::class.java).setAction(ACTION_STOP),
            )
        }

        fun rotateTls(context: Context) {
            val intent = Intent(context, PcControlLanService::class.java).setAction(ACTION_ROTATE_TLS)
            if (PcControlSessionStore(context).isActivated()) {
                context.startForegroundService(intent)
            } else {
                PcControlTlsIdentityStore(context).clear()
            }
        }

        fun applyTransportMode(context: Context, useHttps: Boolean) {
            val store = PcControlSessionStore(context)
            store.setUseHttps(useHttps)
            if (store.isActivated()) {
                val intent = Intent(context, PcControlLanService::class.java)
                    .setAction(ACTION_APPLY_TRANSPORT_MODE)
                    .putExtra(EXTRA_USE_HTTPS, useHttps)
                context.startForegroundService(intent)
            }
        }
    }
}

/** Process-local mirror of the listener state, useful in logs and diagnostics. */
object PcControlLanStateHolder {
    @Volatile
    var state: String = PcControlLanState.STOPPED
        private set

    @Volatile
    var address: String = ""
        private set

    @Volatile
    var reason: String = ""
        private set

    @Volatile
    var tlsFingerprint: String = ""
        private set

    @Volatile
    var transportScheme: String = "https"
        private set

    fun publish(
        nextState: String,
        nextAddress: String,
        nextReason: String,
        nextTlsFingerprint: String = "",
        nextTransportScheme: String = "https",
    ) {
        state = nextState
        address = nextAddress
        reason = nextReason
        tlsFingerprint = nextTlsFingerprint
        transportScheme = nextTransportScheme
    }
}

object PcControlLanState {
    const val LISTENING = "listening"
    const val STOPPED = "stopped"
    const val ERROR = "error"
}

/**
 * Whether a stop still has to be reported to the app. Paths that already told
 * the app about the stop, or about a failure it must keep showing, skip the
 * extra frame; expiry, deactivation and an explicit stop do not, or the app
 * would keep displaying "listening" for a socket this process has closed.
 */
internal fun shouldReportStop(lastReportedState: String?): Boolean =
    lastReportedState != PcControlLanState.STOPPED && lastReportedState != PcControlLanState.ERROR

internal object PcControlReconnectPolicy {
    private const val BASE_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 30_000L

    fun delayMs(attempt: Int): Long {
        val exponent = attempt.coerceIn(0, 5)
        return (BASE_DELAY_MS shl exponent).coerceAtMost(MAX_DELAY_MS)
    }
}

/**
 * Answers the unauthenticated discovery probe. The reply contains only the
 * address, the port, the protocol version and the generic device model: no
 * secret, no pairing code, no client information.
 */
class PcControlDiscoveryResponder(
    private val port: Int,
    private val deviceLabel: String,
    private val bindPort: Int = top.linkora.pccontrol.contract.transport.PcControlTransport.DISCOVERY_PORT,
) {
    private val running = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    /** The port actually bound, or -1 before start. */
    val boundPort: Int
        get() = socket?.localPort ?: -1

    fun start() {
        if (!running.compareAndSet(false, true)) return
        // Broadcast probes arrive on the interface, not on its unicast address,
        // so the socket must bind the wildcard address to hear them.
        val nextSocket = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(java.net.InetSocketAddress(bindPort))
            }
        }.getOrNull()
        if (nextSocket == null) {
            running.set(false)
            return
        }
        nextSocket.broadcast = true
        socket = nextSocket
        thread = Thread({
            val buffer = ByteArray(128)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                val received = try {
                    nextSocket.receive(packet)
                    true
                } catch (_: Exception) {
                    false
                }
                if (!received) break
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                if (text != top.linkora.pccontrol.contract.transport.PcControlTransport.DISCOVERY_REQUEST) continue
                val reply = buildString {
                    append(top.linkora.pccontrol.contract.transport.PcControlTransport.DISCOVERY_RESPONSE)
                    append(' ').append(port)
                    append(' ').append(top.linkora.pccontrol.contract.PcControlContract.PROTOCOL_VERSION)
                    append(' ').append(deviceLabel.filter { it.isLetterOrDigit() || it in " -_." }.take(32))
                }.toByteArray(Charsets.UTF_8)
                runCatching {
                    nextSocket.send(
                        DatagramPacket(reply, reply.size, packet.address, packet.port),
                    )
                }
            }
        }, "pc-control-discovery").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        thread = null
    }
}
