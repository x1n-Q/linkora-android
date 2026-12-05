package top.linkora.mobile.pccontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import top.linkora.mobile.BuildConfig
import top.linkora.mobile.R
import top.linkora.pccontrol.contract.PcControlContract

/**
 * Exported binder endpoint for the optional PC Control extension. It is
 * protected by the signature-level permission
 * [PcControlContract.PERMISSION] in the manifest and verifies every caller
 * again in [PcControlBroker.onTransact].
 */
class PcControlBrokerService : Service() {
    private lateinit var broker: PcControlBroker
    private lateinit var sessionStore: PcControlSessionStore
    private lateinit var extensionHost: PcControlExtensionHostConnection

    override fun onCreate() {
        super.onCreate()
        sessionStore = PcControlSessionStore(applicationContext)
        extensionHost = PcControlExtensionHostConnection(applicationContext) {
            sessionStore.snapshot().enabled
        }
        val transport = PcControlTransportController.get(applicationContext)
        broker = PcControlBroker(
            protocol = PcControlBrokerProtocol(
                brokerVersion = BuildConfig.VERSION_NAME,
                brokerPackage = BuildConfig.PC_CONTROL_BROKER_PACKAGE,
                accessProvider = sessionStore::access,
                onConnected = sessionStore::recordHandshake,
            ),
            callerInspector = PcControlCallerInspector(applicationContext),
            requestTransport = transport::handleRelay,
            panelTransport = transport::handlePanel,
            stateTransport = transport::handleListenerState,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !sessionStore.snapshot().enabled) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        extensionHost.start()
        return START_REDELIVER_INTENT
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (
            intent?.action == BuildConfig.PC_CONTROL_BROKER_ACTION &&
            sessionStore.snapshot().enabled
        ) {
            // The extension is a foreground LAN listener, but its Binder peer is
            // a separate process. Promote this half too so an OEM cannot freeze
            // the dashboard authority as soon as the display sleeps.
            startInForeground()
            extensionHost.start()
            broker
        } else {
            null
        }

    override fun onDestroy() {
        extensionHost.stop()
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.pc_control_broker_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.pc_control_broker_channel_description)
                setShowBadge(false)
            },
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.pc_control_broker_notification_title))
            .setContentText(getString(R.string.pc_control_broker_notification_text))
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
        private const val CHANNEL_ID = "pc_control_broker"
        private const val NOTIFICATION_ID = 7302
        private const val ACTION_START = "top.linkora.mobile.pccontrol.START_BROKER"
        private const val ACTION_STOP = "top.linkora.mobile.pccontrol.STOP_BROKER"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PcControlBrokerService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, PcControlBrokerService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
