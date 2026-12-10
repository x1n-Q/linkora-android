package top.linkora.mobile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import top.linkora.mobile.auth.LinkoraAuthViewModel
import top.linkora.mobile.auth.LinkoraAuthUrlPolicy
import top.linkora.mobile.connector.TunnelConnectorService
import top.linkora.mobile.connector.TunnelConnectorStatus
import top.linkora.mobile.database.DatabaseExplorerViewModel
import top.linkora.mobile.mariadb.MariaDbRuntimeViewModel
import top.linkora.mobile.marketplace.MarketplaceViewModel
import top.linkora.mobile.marketplace.MarketplaceInstallEvent
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.node.NodeRuntimeViewModel
import top.linkora.mobile.php.PhpRuntimeViewModel
import top.linkora.mobile.pccontrol.PcControlSettingsViewModel
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectServerService
import top.linkora.mobile.project.ProjectWorkspaceState
import top.linkora.mobile.project.ProjectWorkspaceViewModel
import top.linkora.mobile.publish.PublishViewModel
import top.linkora.mobile.runtime.RuntimePackViewModel
import top.linkora.mobile.runtime.RuntimePackDownloadViewModel
import top.linkora.mobile.runtime.RuntimeServiceRestorer
import top.linkora.mobile.settings.AppModeViewModel
import top.linkora.mobile.settings.HostingSettingsViewModel
import top.linkora.mobile.settings.ThemeModeSettings
import top.linkora.mobile.settings.ThemeModeViewModel
import top.linkora.mobile.sqlite.SqliteExplorerViewModel
import top.linkora.mobile.ui.LinkoraApp
import top.linkora.mobile.ui.theme.LinkoraTheme
import top.linkora.mobile.update.AppUpdateViewModel
import top.linkora.mobile.nginx.NginxRuntimeViewModel
import top.linkora.mobile.valkey.ValkeyExplorerViewModel
import top.linkora.mobile.valkey.ValkeyRuntimeViewModel

class MainActivity : ComponentActivity() {
    private val authViewModel: LinkoraAuthViewModel by viewModels()
    private val projectViewModel: ProjectWorkspaceViewModel by viewModels()
    private val publishViewModel: PublishViewModel by viewModels()
    private val nodeRuntimeViewModel: NodeRuntimeViewModel by viewModels()
    private val phpRuntimeViewModel: PhpRuntimeViewModel by viewModels()
    private val mariaDbRuntimeViewModel: MariaDbRuntimeViewModel by viewModels()
    private val valkeyRuntimeViewModel: ValkeyRuntimeViewModel by viewModels()
    private val valkeyExplorerViewModel: ValkeyExplorerViewModel by viewModels()
    private val nginxRuntimeViewModel: NginxRuntimeViewModel by viewModels()
    private val genericRuntimeViewModel: top.linkora.mobile.platform.GenericRuntimeViewModel by viewModels()
    private val databaseExplorerViewModel: DatabaseExplorerViewModel by viewModels()
    private val sqliteExplorerViewModel: SqliteExplorerViewModel by viewModels()
    private val marketplaceViewModel: MarketplaceViewModel by viewModels()
    private val runtimePackViewModel: RuntimePackViewModel by viewModels()
    private val runtimeDownloadViewModel: RuntimePackDownloadViewModel by viewModels()
    private val appModeViewModel: AppModeViewModel by viewModels()
    private val hostingSettingsViewModel: HostingSettingsViewModel by viewModels()
    private val themeModeViewModel: ThemeModeViewModel by viewModels()
    private val appUpdateViewModel: AppUpdateViewModel by viewModels()
    private val pcControlViewModel: PcControlSettingsViewModel by viewModels()
    private var pendingRuntimeAction: (() -> Unit)? = null
    private var pendingRuntimeInstallId: String? = null
    private var pendingAutoInstallId: String? = null
    private var pendingMarketplaceInstall: MarketplaceListing? = null
    private var activeMarketplaceInstall: MarketplaceListing? = null
    private var pendingAppUpdateInstall = false
    private var pendingAutoAppUpdateInstall = false
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        pendingRuntimeAction?.invoke()
        pendingRuntimeAction = null
    }
    private val projectFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        val grantedFlags = result.data?.flags?.and(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        ) ?: 0
        if (grantedFlags != 0) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, grantedFlags)
            }
        }
        val activeWorkspace =
            (projectViewModel.uiState.value as? ProjectWorkspaceState.Ready)?.workspace
        if (activeWorkspace?.kind == ProjectKind.Node) nodeRuntimeViewModel.stop()
        if (activeWorkspace?.kind == ProjectKind.Php) phpRuntimeViewModel.stop()
        mariaDbRuntimeViewModel.stop()
        TunnelConnectorService.stop(this)
        projectViewModel.selectProjectFolder(uri)
    }
    private val sqliteImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            sqliteExplorerViewModel.stageSqlImport(uri)
        }
    }
    private val mariaDbImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            databaseExplorerViewModel.stageSqlImport(uri)
        }
    }
    private val runtimeInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        runtimePackViewModel.refresh()
        runtimeDownloadViewModel.refresh()
    }
    private val marketplaceInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        activeMarketplaceInstall?.let(marketplaceViewModel::removeInstaller)
        activeMarketplaceInstall = null
        marketplaceViewModel.refresh()
    }
    private val appUpdateInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appUpdateViewModel.refresh()
    }
    private val pcControlBatteryLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        launchExtensionPersistenceSetup()
        pcControlViewModel.refresh()
    }
    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (pendingAppUpdateInstall) {
            pendingAppUpdateInstall = false
            if (packageManager.canRequestPackageInstalls()) launchAppUpdateInstaller()
            return@registerForActivityResult
        }
        val marketplaceListing = pendingMarketplaceInstall
        pendingMarketplaceInstall = null
        if (marketplaceListing != null) {
            if (packageManager.canRequestPackageInstalls()) {
                requestMarketplaceInstall(marketplaceListing)
            }
            return@registerForActivityResult
        }
        val runtimeId = pendingRuntimeInstallId
        pendingRuntimeInstallId = null
        if (runtimeId != null && packageManager.canRequestPackageInstalls()) {
            launchRuntimeInstaller(runtimeId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RuntimeServiceRestorer.restore(this)
        val initialDark = ThemeModeSettings(this).isDarkNow(this)
        applySystemBars(initialDark)

        setContent {
            val authState by authViewModel.uiState.collectAsState()
            val projectState by projectViewModel.uiState.collectAsState()
            val publishState by publishViewModel.uiState.collectAsState()
            val connectorState by TunnelConnectorStatus.state.collectAsState()
            val nodeRuntimeState by nodeRuntimeViewModel.uiState.collectAsState()
            val phpRuntimeState by phpRuntimeViewModel.uiState.collectAsState()
            val mariaDbRuntimeState by mariaDbRuntimeViewModel.uiState.collectAsState()
            val valkeyRuntimeState by valkeyRuntimeViewModel.state.collectAsState()
            val valkeyExplorerState by valkeyExplorerViewModel.state.collectAsState()
            val nginxRuntimeState by nginxRuntimeViewModel.runtimeState.collectAsState()
            val nginxControlState by nginxRuntimeViewModel.controlState.collectAsState()
            val genericRuntimes by genericRuntimeViewModel.runtimes.collectAsState()
            val genericExtensions by genericRuntimeViewModel.extensions.collectAsState()
            val databaseExplorerState by databaseExplorerViewModel.uiState.collectAsState()
            val sqliteExplorerState by sqliteExplorerViewModel.uiState.collectAsState()
            val marketplaceState by marketplaceViewModel.state.collectAsState()
            val marketplaceInstallingIds by marketplaceViewModel.installingIds.collectAsState()
            val runtimePackState by runtimePackViewModel.uiState.collectAsState()
            val runtimeDownloadState by runtimeDownloadViewModel.uiState.collectAsState()
            val appMode by appModeViewModel.mode.collectAsState()
            val hostingSettings by hostingSettingsViewModel.state.collectAsState()
            val themeMode by themeModeViewModel.mode.collectAsState()
            val appUpdateState by appUpdateViewModel.state.collectAsState()
            val pcControlState by pcControlViewModel.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = themeMode.resolveDark(systemDark)

            LaunchedEffect(darkTheme) {
                applySystemBars(darkTheme)
            }

            LaunchedEffect(authViewModel) {
                authViewModel.browserRequests.collect(::openWebSignIn)
            }
            LaunchedEffect(runtimeDownloadViewModel) {
                runtimeDownloadViewModel.installRequests.collect { runtimeId ->
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        requestRuntimeInstall(runtimeId)
                    } else {
                        pendingAutoInstallId = runtimeId
                    }
                }
            }
            LaunchedEffect(appUpdateViewModel) {
                appUpdateViewModel.installRequests.collect {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        requestAppUpdateInstall()
                    } else {
                        pendingAutoAppUpdateInstall = true
                    }
                }
            }
            LaunchedEffect(marketplaceViewModel) {
                marketplaceViewModel.installEvents.collect { event ->
                    when (event) {
                        is MarketplaceInstallEvent.Ready -> {
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                requestMarketplaceInstall(event.listing)
                            } else {
                                pendingMarketplaceInstall = event.listing
                            }
                        }
                        is MarketplaceInstallEvent.Failed -> Toast.makeText(
                            this@MainActivity,
                            event.message,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }

            LinkoraTheme(darkTheme = darkTheme) {
                LinkoraApp(
                    appMode = appMode,
                    themeMode = themeMode,
                    onSelectThemeMode = themeModeViewModel::select,
                    hostingAccess = hostingSettings.access,
                    localNetworkUrl = hostingSettings.localNetworkUrl,
                    authState = authState,
                    projectState = projectState,
                    publishState = publishState,
                    connectorState = connectorState,
                    nodeRuntimeState = nodeRuntimeState,
                    phpRuntimeState = phpRuntimeState,
                    mariaDbRuntimeState = mariaDbRuntimeState,
                    valkeyRuntimeState = valkeyRuntimeState,
                    valkeyExplorerState = valkeyExplorerState,
                    nginxRuntimeState = nginxRuntimeState,
                    nginxControlState = nginxControlState,
                    databaseExplorerState = databaseExplorerState,
                    sqliteExplorerState = sqliteExplorerState,
                    runtimePackState = runtimePackState,
                    runtimeDownloadState = runtimeDownloadState,
                    marketplaceState = marketplaceState,
                    marketplaceInstallingIds = marketplaceInstallingIds,
                    appUpdateState = appUpdateState,
                    pcControlState = pcControlState,
                    onSelectAppMode = appModeViewModel::select,
                    onSelectHostingAccess = { access ->
                        hostingSettingsViewModel.select(access)
                        val activeWorkspace =
                            (projectViewModel.uiState.value as? ProjectWorkspaceState.Ready)?.workspace
                        when (activeWorkspace?.kind) {
                            ProjectKind.Static -> runWithRuntimeNotification {
                                ProjectServerService.restart(this)
                            }
                            ProjectKind.Node -> if (nodeRuntimeState.isRunning) {
                                runWithRuntimeNotification(nodeRuntimeViewModel::restart)
                            }
                            ProjectKind.Php -> if (phpRuntimeState.isRunning) {
                                runWithRuntimeNotification(phpRuntimeViewModel::restart)
                            }
                            null -> Unit
                        }
                    },
                    onStartSignIn = authViewModel::startSignIn,
                    onReopenBrowser = authViewModel::reopenBrowser,
                    onCancelSignIn = authViewModel::cancelSignIn,
                    onSignOut = authViewModel::signOut,
                    onRetryProject = projectViewModel::restoreProject,
                    onPrepareProject = { projectId ->
                        val activeWorkspace =
                            (projectViewModel.uiState.value as? ProjectWorkspaceState.Ready)?.workspace
                        if (activeWorkspace?.kind == ProjectKind.Node) nodeRuntimeViewModel.stop()
                        if (activeWorkspace?.kind == ProjectKind.Php) phpRuntimeViewModel.stop()
                        mariaDbRuntimeViewModel.stop()
                        TunnelConnectorService.stop(this)
                        projectViewModel.prepareProject(projectId)
                    },
                    onLoadPublish = publishViewModel::load,
                    onClaimHostname = publishViewModel::claim,
                    onConnectHostname = publishViewModel::connect,
                    onConnectOwnDomain = { hostname, token ->
                        runWithRuntimeNotification {
                            TunnelConnectorService.start(this, hostname, token)
                        }
                    },
                    onOpenFiles = ::chooseProjectFolder,
                    onUpdateLaunchCommand = { command ->
                        val activeWorkspace =
                            (projectViewModel.uiState.value as? ProjectWorkspaceState.Ready)?.workspace
                        if (activeWorkspace?.kind == ProjectKind.Node) nodeRuntimeViewModel.stop()
                        if (activeWorkspace?.kind == ProjectKind.Php) phpRuntimeViewModel.stop()
                        projectViewModel.updateLaunchCommand(command)
                    },
                    onStopConnector = { TunnelConnectorService.stop(this) },
                    onStartNode = {
                        runWithRuntimeNotification(nodeRuntimeViewModel::start)
                    },
                    onRestartNode = {
                        runWithRuntimeNotification(nodeRuntimeViewModel::restart)
                    },
                    onStopNode = nodeRuntimeViewModel::stop,
                    onInstallNodeDependencies = {
                        runWithRuntimeNotification(nodeRuntimeViewModel::installDependencies)
                    },
                    onStartPhp = {
                        runWithRuntimeNotification(phpRuntimeViewModel::start)
                    },
                    onRestartPhp = {
                        runWithRuntimeNotification(phpRuntimeViewModel::restart)
                    },
                    onStopPhp = phpRuntimeViewModel::stop,
                    onStartMariaDb = {
                        runWithRuntimeNotification(mariaDbRuntimeViewModel::start)
                    },
                    onRestartMariaDb = {
                        runWithRuntimeNotification(mariaDbRuntimeViewModel::restart)
                    },
                    onStopMariaDb = mariaDbRuntimeViewModel::stop,
                    onStartValkey = {
                        runWithRuntimeNotification(valkeyRuntimeViewModel::start)
                    },
                    onRestartValkey = {
                        runWithRuntimeNotification(valkeyRuntimeViewModel::restart)
                    },
                    onStopValkey = valkeyRuntimeViewModel::stop,
                    onRefreshValkeyExplorer = { valkeyExplorerViewModel.refresh() },
                    onSetValkeyExplorerMode = valkeyExplorerViewModel::setMode,
                    onInspectValkeyKey = valkeyExplorerViewModel::inspectKey,
                    onClearValkeySelection = valkeyExplorerViewModel::clearSelection,
                    onSetValkeyKey = valkeyExplorerViewModel::setKey,
                    onDeleteValkeyKey = valkeyExplorerViewModel::deleteKey,
                    onUpdateValkeyCommand = valkeyExplorerViewModel::updateCommand,
                    onRunValkeyCommand = valkeyExplorerViewModel::runCommand,
                    onStartNginx = {
                        runWithRuntimeNotification(nginxRuntimeViewModel::start)
                    },
                    onRestartNginx = {
                        runWithRuntimeNotification(nginxRuntimeViewModel::restart)
                    },
                    onStopNginx = nginxRuntimeViewModel::stop,
                    onRefreshNginx = nginxRuntimeViewModel::refresh,
                    onUpdateNginxSettings = { settings -> nginxRuntimeViewModel.updateSettings(settings) },
                    onUpdateNginxConfigDraft = nginxRuntimeViewModel::updateConfigDraft,
                    onTestNginxConfig = nginxRuntimeViewModel::testConfig,
                    onSaveNginxCustomConfig = { nginxRuntimeViewModel.saveCustomConfig() },
                    onResetNginxDefaultConfig = nginxRuntimeViewModel::resetDefaultConfig,
                    genericRuntimes = genericRuntimes,
                    onRefreshGenericRuntime = genericRuntimeViewModel::refreshStatusAndLogs,
                    onStartGenericRuntime = { id ->
                        runWithRuntimeNotification { genericRuntimeViewModel.start(id) }
                    },
                    onStopGenericRuntime = genericRuntimeViewModel::stop,
                    onSaveGenericRuntimeSettings = genericRuntimeViewModel::saveSettings,
                    onInvokeGenericRuntimeAction = { id, action ->
                        genericRuntimeViewModel.invokeAction(id, action)
                    },
                    genericExtensions = genericExtensions,
                    onApproveExtensionCapabilities = genericRuntimeViewModel::approveExtensionCapabilities,
                    onRevokeExtensionAccess = genericRuntimeViewModel::revokeExtensionAccess,
                    onDownloadRuntime = runtimeDownloadViewModel::download,
                    onCancelRuntimeDownload = runtimeDownloadViewModel::cancel,
                    onInstallRuntime = ::requestRuntimeInstall,
                    onRemoveRuntimeInstaller = runtimeDownloadViewModel::removeInstaller,
                    onRefreshMarketplace = marketplaceViewModel::refresh,
                    onInstallMarketplace = marketplaceViewModel::install,
                    onOpenMarketplace = { listing, installed ->
                        openMarketplaceProvider(
                            packageName = installed.packageName,
                            action = listing.openAction ?: installed.openAction,
                        )
                    },
                    onOpenInstalledProvider = { installed ->
                        openMarketplaceProvider(
                            packageName = installed.packageName,
                            action = installed.openAction,
                        )
                    },
                    onCheckForAppUpdate = appUpdateViewModel::checkForUpdate,
                    onDownloadAppUpdate = appUpdateViewModel::download,
                    onCancelAppUpdate = appUpdateViewModel::cancelDownload,
                    onInstallAppUpdate = ::requestAppUpdateInstall,
                    onSetPcControlEnabled = pcControlViewModel::setEnabled,
                    onReconnectPcControl = pcControlViewModel::reconnect,
                    onConfigurePcControlPersistence = ::configurePcControlPersistence,
                    onOpenPcControlPairing = pcControlViewModel::openPairing,
                    onClosePcControlPairing = pcControlViewModel::closePairing,
                    onSetPairedPcManagement = pcControlViewModel::setClientManagement,
                    onRemovePairedPc = pcControlViewModel::removePc,
                    onRevokePcControlAccess = pcControlViewModel::revokeAll,
                    onRevokePanelSession = pcControlViewModel::revokePanelSession,
                    onRevokeAllPanelSessions = pcControlViewModel::revokeAllPanelSessions,
                    onRotatePcControlTls = pcControlViewModel::rotateTlsIdentity,
                    onSetRequireBrowserPairing = pcControlViewModel::setRequireBrowserPairing,
                    onSetUseHttps = pcControlViewModel::setUseHttps,
                    onRefreshDatabaseExplorer = databaseExplorerViewModel::refresh,
                    onSetDatabaseExplorerMode = databaseExplorerViewModel::setMode,
                    onShowDatabaseTables = databaseExplorerViewModel::showTables,
                    onSelectDatabaseTable = databaseExplorerViewModel::selectTable,
                    onUpdateDatabaseQuery = databaseExplorerViewModel::updateQuery,
                    onRunDatabaseQuery = databaseExplorerViewModel::runQuery,
                    onChooseDatabaseImport = { mariaDbImportLauncher.launch(arrayOf("*/*")) },
                    onConfirmDatabaseImport = databaseExplorerViewModel::confirmSqlImport,
                    onDismissDatabaseImport = databaseExplorerViewModel::dismissSqlImport,
                    onOpenSqliteExplorer = sqliteExplorerViewModel::openProject,
                    onRefreshSqliteExplorer = sqliteExplorerViewModel::refresh,
                    onSelectSqliteDatabase = sqliteExplorerViewModel::selectDatabase,
                    onUpdateSqliteNewDatabaseName = sqliteExplorerViewModel::updateNewDatabaseName,
                    onCreateSqliteDatabase = sqliteExplorerViewModel::createDatabase,
                    onSetSqliteTab = sqliteExplorerViewModel::setTab,
                    onShowSqliteTables = sqliteExplorerViewModel::showAllTables,
                    onSelectSqliteTable = sqliteExplorerViewModel::selectTable,
                    onUpdateSqliteQuery = sqliteExplorerViewModel::updateQuery,
                    onSetSqliteAllowWrites = sqliteExplorerViewModel::setAllowWrites,
                    onRunSqliteQuery = sqliteExplorerViewModel::runQuery,
                    onChooseSqliteImport = { sqliteImportLauncher.launch(arrayOf("*/*")) },
                    onUpdateSqliteImportTargetName = sqliteExplorerViewModel::updateImportTargetName,
                    onSetSqliteImportReplace = sqliteExplorerViewModel::setImportReplace,
                    onConfirmSqliteImport = sqliteExplorerViewModel::confirmSqlImport,
                    onDismissSqliteImport = sqliteExplorerViewModel::dismissSqlImport,
                    onRequestSqliteRestoreBackup = sqliteExplorerViewModel::requestRestoreBackup,
                    onConfirmSqliteRestoreBackup = sqliteExplorerViewModel::confirmRestoreBackup,
                    onDismissSqliteRestoreBackup = sqliteExplorerViewModel::dismissRestoreBackup,
                    onCancelSqliteOperation = sqliteExplorerViewModel::cancelActiveOperation,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        runtimePackViewModel.refresh()
        genericRuntimeViewModel.refreshDiscovery()
        runtimeDownloadViewModel.refresh()
        marketplaceViewModel.refresh()
        appUpdateViewModel.refresh()
        hostingSettingsViewModel.refresh()
        pcControlViewModel.refresh()
        pendingAutoInstallId?.let { runtimeId ->
            pendingAutoInstallId = null
            requestRuntimeInstall(runtimeId)
        }
        if (pendingAutoAppUpdateInstall) {
            pendingAutoAppUpdateInstall = false
            requestAppUpdateInstall()
        }
        pendingMarketplaceInstall?.let { listing ->
            pendingMarketplaceInstall = null
            requestMarketplaceInstall(listing)
        }
    }

    private fun openWebSignIn(url: String) {
        val allowedUrl = LinkoraAuthUrlPolicy.allowedUrl(url) ?: return
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .build()
            .launchUrl(this, Uri.parse(allowedUrl))
    }

    private fun runWithRuntimeNotification(action: () -> Unit) {
        val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        if (permissionGranted) {
            action()
            return
        }

        pendingRuntimeAction = action
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestRuntimeInstall(runtimeId: String) {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingRuntimeInstallId = runtimeId
            unknownSourcesLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        launchRuntimeInstaller(runtimeId)
    }

    private fun requestMarketplaceInstall(listing: MarketplaceListing) {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingMarketplaceInstall = listing
            unknownSourcesLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        marketplaceViewModel.createInstallIntent(listing)?.let { intent ->
            activeMarketplaceInstall = listing
            marketplaceInstallLauncher.launch(intent)
        }
    }

    private fun openMarketplaceProvider(packageName: String, action: String?) {
        if (action.isNullOrBlank()) return
        val intent = Intent(action).setPackage(packageName)
        val resolved = intent.resolveActivity(packageManager)
            ?: packageManager.queryIntentActivities(intent, 0)
                .firstOrNull { it.activityInfo.exported }
                ?.activityInfo
                ?.let { android.content.ComponentName(it.packageName, it.name) }
        if (resolved == null) {
            Toast.makeText(this, "This module does not expose an open screen.", Toast.LENGTH_SHORT).show()
            return
        }
        intent.component = resolved
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "Could not open this module.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun configurePcControlPersistence() {
        val notificationsAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        if (!notificationsAllowed) {
            pendingRuntimeAction = ::configurePcControlPersistence
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val powerManager = getSystemService(PowerManager::class.java)
        if (!powerManager.isIgnoringBatteryOptimizations(packageName)) {
            pcControlBatteryLauncher.launch(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        launchExtensionPersistenceSetup()
    }

    private fun launchExtensionPersistenceSetup() {
        runCatching {
            startActivity(
                Intent().apply {
                    setClassName(
                        BuildConfig.PC_CONTROL_EXTENSION_PACKAGE,
                        "top.linkora.extension.pccontrol.PcControlPersistenceActivity",
                    )
                    action = "top.linkora.pccontrol.extension.CONFIGURE_PERSISTENCE"
                },
            )
        }
    }

    private fun launchRuntimeInstaller(runtimeId: String) {
        runtimeDownloadViewModel.createInstallIntent(runtimeId)?.let(runtimeInstallLauncher::launch)
    }

    private fun requestAppUpdateInstall() {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingAppUpdateInstall = true
            unknownSourcesLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        launchAppUpdateInstaller()
    }

    private fun launchAppUpdateInstaller() {
        appUpdateViewModel.createInstallIntent()?.let(appUpdateInstallLauncher::launch)
    }

    private fun chooseProjectFolder() {
        val folderUri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download/LinkoraProjects",
        )
        projectFolderLauncher.launch(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri)
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                )
            },
        )
    }

    private fun applySystemBars(dark: Boolean) {
        val style = if (dark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(
            statusBarStyle = style,
            navigationBarStyle = style,
        )
        window.decorView.setBackgroundColor(if (dark) 0xFF171916.toInt() else 0xFFF7F8F6.toInt())
    }
}

