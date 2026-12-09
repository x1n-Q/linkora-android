package top.linkora.mobile.pccontrol

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.linkora.mobile.BuildConfig
import top.linkora.pccontrol.contract.transport.PcControlAuditEvent
import top.linkora.pccontrol.contract.transport.PcControlPanelSession
import top.linkora.pccontrol.contract.transport.PcControlTls
import top.linkora.pccontrol.contract.transport.PcControlTransport

enum class PcControlStatus {
    NotInstalled,
    SignatureMismatch,
    Disabled,
    Waiting,
    Connected,
}

data class PcControlUiState(
    val status: PcControlStatus = PcControlStatus.NotInstalled,
    val installedVersion: String? = null,
    val enabled: Boolean = false,
    val lastHandshakeAtEpochMs: Long? = null,
    val sessionExpiresAtEpochMs: Long? = null,
    val lanAddress: String? = null,
    val lanPort: Int = PcControlTransport.DEFAULT_PORT,
    val requireBrowserPairing: Boolean = true,
    val useHttps: Boolean = true,
    val securityPersistenceError: String? = null,
    val activeTransportScheme: String = "https",
    val securityWarnings: List<String> = emptyList(),
    val tlsFingerprint: String? = null,
    val transportState: String = "stopped",
    val transportReason: String = "",
    val pairingCode: String? = null,
    val pairingExpiresAtEpochMs: Long? = null,
    val pairingAttemptsLeft: Int = 0,
    val pairingAllowManagement: Boolean = true,
    val pairedPcs: List<PcControlPairedClient> = emptyList(),
    val panelSessions: List<PcControlPanelSession> = emptyList(),
    val auditEvents: List<PcControlAuditEvent> = emptyList(),
    val mainNotificationsAllowed: Boolean = true,
    val extensionNotificationsAllowed: Boolean = true,
    val mainBatteryExempt: Boolean = false,
    val extensionBatteryExempt: Boolean = false,
) {
    val persistenceReady: Boolean
        get() = mainNotificationsAllowed && extensionNotificationsAllowed &&
            mainBatteryExempt && extensionBatteryExempt

    val statusLabel: String
        get() = when (status) {
            PcControlStatus.NotInstalled -> "Not installed"
            PcControlStatus.SignatureMismatch -> "Untrusted"
            PcControlStatus.Disabled -> "Off"
            PcControlStatus.Waiting -> "Connecting"
            PcControlStatus.Connected -> "Ready"
        }

    val summary: String
        get() = when (status) {
            PcControlStatus.NotInstalled -> "Install the optional Linkora Server Management extension first."
            PcControlStatus.SignatureMismatch -> "The installed extension has a different signing certificate."
            PcControlStatus.Disabled -> "The phone-hosted dashboard is disabled."
            PcControlStatus.Waiting -> "Waiting for the extension to complete its local link."
            PcControlStatus.Connected -> when {
                !useHttps && !requireBrowserPairing ->
                    "Serving on unencrypted HTTP without browser pairing on this phone's LAN."
                !useHttps ->
                    "Serving on unencrypted HTTP on this phone's LAN (HTTPS is disabled)."
                !requireBrowserPairing ->
                    "Serving on HTTPS without browser pairing on this phone's LAN."
                else ->
                    "The dashboard is available over HTTPS with browser pairing on this phone's LAN."
            }
        }
}

class PcControlSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val sessionStore = PcControlSessionStore(appContext)
    private val transport = PcControlTransportController.get(appContext)
    private val inspector = PcControlCallerInspector(appContext)
    private val telemetry = PhoneTelemetryCollector(appContext)
    private val _state = MutableStateFlow(PcControlUiState())
    val state = _state.asStateFlow()

    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private var lastReactivationAtEpochMs = 0L
    private var openedThisSession = false
    private var securityPersistenceError: String? = null

    init {
        sessionStore.registerListener(preferencesListener)
        transport.registerListener(preferencesListener)
        if (sessionStore.snapshot().enabled) {
            runCatching { PcControlBrokerService.start(appContext) }
        }
        refresh()
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled && (!isInstalled() || !inspector.isTrustedExtension())) {
            refresh()
            return
        }
        if (!enabled) {
            transport.revokeAll()
        }
        sessionStore.setEnabled(enabled)
        if (enabled) {
            PcControlBrokerService.start(appContext)
        }
        notifyExtension(enabled)
        if (!enabled) {
            PcControlBrokerService.stop(appContext)
        }
        refresh()
    }

    fun reconnect() {
        if (!isInstalled() || !inspector.isTrustedExtension()) {
            refresh()
            return
        }
        if (sessionStore.snapshot().enabled) {
            PcControlBrokerService.start(appContext)
            notifyExtension(true)
        }
        refresh()
    }

    fun refresh() {
        val packageInfo = telemetry.extensionPackageInfo()
        val trusted = packageInfo != null && inspector.isTrustedExtension()
        val snapshot = sessionStore.snapshot()
        reactivateIfNeeded(snapshot, trusted)
        val listener = transport.listener()
        val view = PcControlListenerPresentation.present(
            reportedState = listener.state,
            reportedReason = listener.reason,
            enabled = snapshot.enabled,
            sessionExpiresAtEpochMs = snapshot.session?.expiresAtEpochMs,
            nowEpochMs = System.currentTimeMillis(),
        )
        val recentHandshake = snapshot.lastHandshakeAtEpochMs?.let {
            System.currentTimeMillis() - it < RECENT_HANDSHAKE_MS
        } == true
        val status = when {
            packageInfo == null -> PcControlStatus.NotInstalled
            !trusted -> PcControlStatus.SignatureMismatch
            !snapshot.enabled -> PcControlStatus.Disabled
            recentHandshake && snapshot.session != null &&
                view.state == TRANSPORT_LISTENING -> PcControlStatus.Connected
            else -> PcControlStatus.Waiting
        }
        val pairing = transport.activePairingWindow()
        val powerManager = appContext.getSystemService(PowerManager::class.java)
        val mainPackage = appContext.packageName
        val extensionPackage = BuildConfig.PC_CONTROL_EXTENSION_PACKAGE
        fun notificationsAllowed(packageName: String): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                appContext.packageManager.checkPermission(
                    Manifest.permission.POST_NOTIFICATIONS,
                    packageName,
                ) == PackageManager.PERMISSION_GRANTED
        fun batteryExempt(packageName: String): Boolean = runCatching {
            powerManager.isIgnoringBatteryOptimizations(packageName)
        }.getOrDefault(false)
        val security = transport.panelSecurityConfig()
        val effectiveScheme = if (security.useHttps) "https" else "http"
        _state.value = PcControlUiState(
            status = status,
            installedVersion = packageInfo?.versionName,
            enabled = snapshot.enabled,
            lastHandshakeAtEpochMs = snapshot.lastHandshakeAtEpochMs,
            sessionExpiresAtEpochMs = snapshot.session?.expiresAtEpochMs,
            lanAddress = listener.address.ifBlank { null }
                .takeIf { view.state == TRANSPORT_LISTENING },
            lanPort = PcControlTransport.DEFAULT_PORT,
            requireBrowserPairing = security.requirePairing,
            useHttps = security.useHttps,
            securityPersistenceError = securityPersistenceError,
            activeTransportScheme = effectiveScheme,
            securityWarnings = security.activeWarnings(),
            tlsFingerprint = if (security.useHttps &&
                view.state == TRANSPORT_LISTENING &&
                listener.transportScheme == "https" &&
                PcControlTls.isValidFingerprint(listener.tlsFingerprint)
            ) {
                PcControlTls.formatFingerprint(listener.tlsFingerprint)
            } else {
                null
            },
            transportState = view.state,
            transportReason = view.reason,
            pairingCode = if (security.requirePairing) pairing?.code else null,
            pairingExpiresAtEpochMs = if (security.requirePairing) pairing?.expiresAtEpochMs else null,
            pairingAttemptsLeft = if (security.requirePairing) pairing?.attemptsLeft ?: 0 else 0,
            pairingAllowManagement = pairing?.allowManagement ?: true,
            pairedPcs = transport.pairedClients(),
            panelSessions = if (security.requirePairing) transport.panelSessions() else emptyList(),
            auditEvents = transport.recentAudit(AUDIT_ROWS),
            mainNotificationsAllowed = notificationsAllowed(mainPackage),
            extensionNotificationsAllowed = packageInfo == null ||
                notificationsAllowed(extensionPackage),
            mainBatteryExempt = batteryExempt(mainPackage),
            extensionBatteryExempt = packageInfo == null || batteryExempt(extensionPackage),
        )
    }

    /** Opens the short-lived pairing window the PC companion or browser needs once. */
    fun openPairing(allowManagement: Boolean = true) {
        if (!isInstalled() || !inspector.isTrustedExtension()) {
            refresh()
            return
        }
        transport.openPairingWindow(allowManagement)
        refresh()
    }

    fun setClientManagement(clientId: String, allowed: Boolean) {
        transport.setClientManagement(clientId, allowed)
        refresh()
    }

    fun closePairing() {
        transport.closePairingWindow()
        refresh()
    }

    fun revokePanelSession(sessionId: String) {
        transport.revokePanelSession(sessionId)
        refresh()
    }

    fun revokeAllPanelSessions() {
        transport.revokeAllPanelSessions()
        refresh()
    }

    /**
     * Toggles whether LAN browsers must pair before accessing Server Management.
     * Changing this setting revokes all existing panel sessions and closes open
     * pairing codes.
     */
    fun setRequireBrowserPairing(requirePairing: Boolean) {
        val saved = transport.setRequireBrowserPairing(requirePairing)
        securityPersistenceError = if (!saved && transport.panelSecurityConfig().requirePairing != requirePairing) {
            SECURITY_PERSISTENCE_ERROR
        } else {
            null
        }
        refresh()
    }

    /**
     * Toggles whether Server Management uses HTTPS (TLS 1.2/1.3) or explicit
     * unencrypted HTTP, revoking all existing panel sessions and restarting the
     * LAN listener in the selected mode only if durable persistence succeeds.
     */
    fun setUseHttps(useHttps: Boolean) {
        val changed = transport.setUseHttps(useHttps)
        securityPersistenceError = if (!changed && transport.panelSecurityConfig().useHttps != useHttps) {
            SECURITY_PERSISTENCE_ERROR
        } else {
            null
        }
        if (changed && isInstalled() && inspector.isTrustedExtension()) {
            sendExtensionAction(ACTION_APPLY_TRANSPORT_MODE) {
                putExtra(EXTRA_USE_HTTPS, useHttps)
            }
        }
        refresh()
    }

    /**
     * Revokes all existing browser panel sessions and asks the signed extension
     * to generate a fresh ECDSA P-256 TLS certificate with a new fingerprint.
     */
    fun rotateTlsIdentity() {
        if (!transport.panelSecurityConfig().useHttps) {
            refresh()
            return
        }
        transport.rotateTlsIdentity()
        if (isInstalled() && inspector.isTrustedExtension()) {
            sendExtensionAction(ACTION_ROTATE_TLS)
        }
        refresh()
    }

    fun removePc(clientId: String) {
        transport.removeClient(clientId)
        // Removing the last paired PC revokes the transport: leaving the session
        // enabled would let this screen's reactivation reopen the listener.
        if (PcControlRevocation.removeEndsSession(transport.pairedClients().size)) {
            transport.revokeAll()
            sessionStore.setEnabled(false)
            notifyExtension(false)
            PcControlBrokerService.stop(appContext)
        }
        refresh()
    }

    /** Revokes every paired PC and turns PC access off in one step. */
    fun revokeAll() {
        transport.revokeAll()
        sessionStore.setEnabled(false)
        notifyExtension(false)
        PcControlBrokerService.stop(appContext)
        refresh()
    }

    override fun onCleared() {
        sessionStore.unregisterListener(preferencesListener)
        transport.unregisterListener(preferencesListener)
        super.onCleared()
    }

    private fun notifyExtension(enabled: Boolean) {
        sendExtensionAction(if (enabled) ACTION_START_LISTENER else ACTION_STOP_LISTENER)
    }

    private fun sendExtensionAction(
        actionName: String,
        configure: Intent.() -> Unit = {},
    ) {
        val intent = Intent().apply {
            setClassName(
                BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
                PC_CONTROL_ACTIVATION_ACTIVITY_CLASS,
            )
            action = actionName
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            configure()
        }
        val permission = BuildConfig.PC_CONTROL_PERMISSION
        val holdsPermission = appContext.checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED
        runCatching {
            appContext.startActivity(intent)
        }.onSuccess {
            Log.i(
                TAG,
                "Requested PC Control action=$actionName permission=$permission holds=$holdsPermission",
            )
        }.onFailure {
            Log.w(TAG, "PC Control request failed action=$actionName: ${it.message}")
        }
    }

    private fun isInstalled(): Boolean = telemetry.extensionPackageInfo() != null

    /**
     * Brings the listener back when PC access is on but the extension has none,
     * for example after its APK was replaced or a reboot the OEM auto-start cap
     * interrupted. Throttled so preference-driven refreshes cannot loop, and
     * skipped completely unless the signed extension is present.
     */
    private fun reactivateIfNeeded(snapshot: PcControlSessionSnapshot, trusted: Boolean) {
        if (!trusted) return
        val now = System.currentTimeMillis()
        val expiresAt = snapshot.session?.expiresAtEpochMs
        val approved = snapshot.enabled && expiresAt != null && expiresAt > now
        if (!approved) return
        val force = !openedThisSession
        openedThisSession = true
        val listener = transport.listener()
        if (!force && !PcControlReactivation.shouldReactivate(
                enabled = true,
                sessionExpiresAtEpochMs = expiresAt,
                listenerState = listener.state,
                listenerUpdatedAtEpochMs = listener.updatedAtEpochMs,
                nowEpochMs = now,
                lastAttemptAtEpochMs = lastReactivationAtEpochMs,
                extensionTrusted = trusted,
            )
        ) {
            return
        }
        lastReactivationAtEpochMs = now
        notifyExtension(true)
    }

    private companion object {
        const val TAG = "PcControlSettings"
        const val RECENT_HANDSHAKE_MS = 20L * 60L * 1000L
        const val AUDIT_ROWS = 12
        const val PC_CONTROL_ACTIVATION_ACTIVITY_CLASS =
            "top.linkora.extension.pccontrol.PcControlActivationActivity"
        const val ACTION_START_LISTENER =
            "top.linkora.pccontrol.extension.START_LISTENER"
        const val ACTION_STOP_LISTENER =
            "top.linkora.pccontrol.extension.STOP_LISTENER"
        const val ACTION_ROTATE_TLS =
            "top.linkora.pccontrol.extension.ROTATE_TLS"
        const val ACTION_APPLY_TRANSPORT_MODE =
            "top.linkora.pccontrol.extension.APPLY_TRANSPORT_MODE"
        const val EXTRA_USE_HTTPS = "use_https"
        const val TRANSPORT_LISTENING = "listening"
        const val SECURITY_PERSISTENCE_ERROR =
            "Could not confirm this security change was saved. The previous mode remains active for this session; retry before closing the app."
    }
}
