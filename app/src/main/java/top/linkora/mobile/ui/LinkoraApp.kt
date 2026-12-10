package top.linkora.mobile.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HomeWork
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import top.linkora.mobile.R
import top.linkora.mobile.auth.AuthUiState
import top.linkora.mobile.connector.TunnelConnectorState
import top.linkora.mobile.database.DatabaseExplorerMode
import top.linkora.mobile.database.DatabaseExplorerState
import top.linkora.mobile.database.DatabaseHubSnapshot
import top.linkora.mobile.database.DatabaseProviderHub
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.marketplace.MarketplaceModuleType
import top.linkora.mobile.marketplace.MarketplaceRuntimeBridge
import top.linkora.mobile.marketplace.MarketplaceUiState
import top.linkora.mobile.model.ProjectTemplate
import top.linkora.mobile.model.projectTemplates
import top.linkora.mobile.module.KnownLinkoraModules
import top.linkora.mobile.module.LinkoraModuleInspection
import top.linkora.mobile.module.LinkoraModuleState
import top.linkora.mobile.module.LinkoraModuleTrust
import top.linkora.mobile.module.hasReadyModule
import top.linkora.mobile.node.NodeRuntimePhase
import top.linkora.mobile.node.NodeRuntimeState
import top.linkora.mobile.php.PhpRuntimePhase
import top.linkora.mobile.php.PhpRuntimeState
import top.linkora.mobile.pccontrol.PcControlStatus
import top.linkora.mobile.pccontrol.PcControlUiState
import top.linkora.mobile.project.ProjectWorkspace
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.project.ProjectWorkspaceState
import top.linkora.mobile.publish.ManagedHostname
import top.linkora.mobile.publish.PublishUiState
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePackUiState
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimeDownloadPhase
import top.linkora.mobile.runtime.RuntimeDownloadState
import top.linkora.mobile.runtime.RuntimeDownloadUiState
import top.linkora.mobile.settings.AppMode
import top.linkora.mobile.settings.HostingAccess
import top.linkora.mobile.settings.ThemeMode
import top.linkora.mobile.sqlite.SqliteBackupEntry
import top.linkora.mobile.sqlite.SqliteExplorerState
import top.linkora.mobile.sqlite.SqliteExplorerTab
import top.linkora.mobile.ui.theme.LinkoraTheme
import top.linkora.mobile.ui.database.DatabaseExplorerScreen
import top.linkora.mobile.ui.database.DatabaseHubScreen
import top.linkora.mobile.ui.database.SqliteExplorerScreen
import top.linkora.mobile.ui.marketplace.MarketplaceInstalledItem
import top.linkora.mobile.ui.marketplace.MarketplaceModuleIcon
import top.linkora.mobile.ui.marketplace.MarketplaceScreen
import top.linkora.mobile.update.AppUpdatePhase
import top.linkora.mobile.update.AppUpdateState

private enum class OnboardingStep {
    ServiceMode,
    ProjectType,
    WebSignIn,
    Workspace,
    Preview,
    Publish,
}

private enum class CleanRoute {
    Main,
    Project,
    ProjectPicker,
    WebSignIn,
    Preview,
    ManagedPublish,
    StandalonePublish,
    RuntimeManager,
    PcControl,
    DatabaseHub,
    DatabaseExplorer,
    SqliteExplorer,
    ValkeyExplorer,
    NginxControl,
    GenericRuntimeControl,
}

private enum class MainDestination {
    Projects,
    Marketplace,
    Activity,
    Settings,
}

private enum class ProjectSection {
    Overview,
    Logs,
    Publish,
}

private enum class ActionStyle {
    Primary,
    Secondary,
    Neutral,
    Destructive,
}

@Composable
fun LinkoraApp(
    appMode: AppMode?,
    themeMode: ThemeMode = ThemeMode.System,
    onSelectThemeMode: (ThemeMode) -> Unit = {},
    hostingAccess: HostingAccess,
    localNetworkUrl: String?,
    authState: AuthUiState,
    projectState: ProjectWorkspaceState,
    publishState: PublishUiState,
    connectorState: TunnelConnectorState,
    nodeRuntimeState: NodeRuntimeState,
    phpRuntimeState: PhpRuntimeState,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    valkeyExplorerState: top.linkora.mobile.valkey.ValkeyExplorerState = top.linkora.mobile.valkey.ValkeyExplorerState(),
    nginxRuntimeState: top.linkora.mobile.nginx.NginxRuntimeState = top.linkora.mobile.nginx.NginxRuntimeState(),
    nginxControlState: top.linkora.mobile.nginx.NginxControlUiState = top.linkora.mobile.nginx.NginxControlUiState(),
    databaseExplorerState: DatabaseExplorerState,
    sqliteExplorerState: SqliteExplorerState,
    runtimePackState: RuntimePackUiState,
    runtimeDownloadState: RuntimeDownloadUiState,
    marketplaceState: MarketplaceUiState,
    appUpdateState: AppUpdateState,
    pcControlState: PcControlUiState,
    onSelectAppMode: (AppMode) -> Unit,
    onSelectHostingAccess: (HostingAccess) -> Unit,
    onStartSignIn: () -> Unit,
    onReopenBrowser: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRetryProject: () -> Unit,
    onPrepareProject: (String) -> Unit,
    onLoadPublish: () -> Unit,
    onClaimHostname: (String, String) -> Unit,
    onConnectHostname: (ManagedHostname) -> Unit,
    onConnectOwnDomain: (String, String) -> Unit,
    onOpenFiles: () -> Unit,
    onUpdateLaunchCommand: (String) -> Unit,
    onStopConnector: () -> Unit,
    onStartNode: () -> Unit,
    onRestartNode: () -> Unit,
    onStopNode: () -> Unit,
    onInstallNodeDependencies: () -> Unit,
    onStartPhp: () -> Unit,
    onRestartPhp: () -> Unit,
    onStopPhp: () -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onStartValkey: () -> Unit = {},
    onRestartValkey: () -> Unit = {},
    onStopValkey: () -> Unit = {},
    onRefreshValkeyExplorer: () -> Unit = {},
    onSetValkeyExplorerMode: (top.linkora.mobile.valkey.ValkeyExplorerMode) -> Unit = {},
    onInspectValkeyKey: (String) -> Unit = {},
    onClearValkeySelection: () -> Unit = {},
    onSetValkeyKey: (String, String, Long?) -> Unit = { _, _, _ -> },
    onDeleteValkeyKey: (String) -> Unit = {},
    onUpdateValkeyCommand: (String) -> Unit = {},
    onRunValkeyCommand: (String?) -> Unit = {},
    onStartNginx: () -> Unit = {},
    onRestartNginx: () -> Unit = {},
    onStopNginx: () -> Unit = {},
    onRefreshNginx: () -> Unit = {},
    onUpdateNginxSettings: (top.linkora.mobile.nginx.NginxSettings) -> Unit = {},
    onUpdateNginxConfigDraft: (String) -> Unit = {},
    onTestNginxConfig: () -> Unit = {},
    onSaveNginxCustomConfig: () -> Unit = {},
    onResetNginxDefaultConfig: () -> Unit = {},
    genericRuntimes: Map<String, top.linkora.mobile.platform.GenericRuntimeInstanceState> = emptyMap(),
    onRefreshGenericRuntime: (String) -> Unit = {},
    onStartGenericRuntime: (String) -> Unit = {},
    onStopGenericRuntime: (String) -> Unit = {},
    onSaveGenericRuntimeSettings: (String, Map<String, String>) -> Unit = { _, _ -> },
    onInvokeGenericRuntimeAction: (String, String) -> Unit = { _, _ -> },
    genericExtensions: List<top.linkora.mobile.platform.DiscoveredExtensionWithGrant> = emptyList(),
    onApproveExtensionCapabilities: (top.linkora.mobile.platform.DiscoveredGenericExtension, Set<String>) -> Unit = { _, _ -> },
    onRevokeExtensionAccess: (String) -> Unit = {},
    onDownloadRuntime: (String) -> Unit,
    onCancelRuntimeDownload: (String) -> Unit,
    onInstallRuntime: (String) -> Unit,
    onRemoveRuntimeInstaller: (String) -> Unit,
    onRefreshMarketplace: () -> Unit,
    onInstallMarketplace: (MarketplaceListing) -> Unit,
    marketplaceInstallingIds: Set<String>,
    onOpenMarketplace: (MarketplaceListing, MarketplaceInstalledItem) -> Unit,
    onOpenInstalledProvider: (MarketplaceInstalledItem) -> Unit,
    onCheckForAppUpdate: () -> Unit,
    onDownloadAppUpdate: () -> Unit,
    onCancelAppUpdate: () -> Unit,
    onInstallAppUpdate: () -> Unit,
    onSetPcControlEnabled: (Boolean) -> Unit,
    onReconnectPcControl: () -> Unit,
    onConfigurePcControlPersistence: () -> Unit,
    onOpenPcControlPairing: (Boolean) -> Unit,
    onClosePcControlPairing: () -> Unit,
    onSetPairedPcManagement: (String, Boolean) -> Unit,
    onRemovePairedPc: (String) -> Unit,
    onRevokePcControlAccess: () -> Unit,
    onRevokePanelSession: (String) -> Unit,
    onRevokeAllPanelSessions: () -> Unit,
    onRotatePcControlTls: () -> Unit,
    onSetRequireBrowserPairing: (Boolean) -> Unit,
    onSetUseHttps: (Boolean) -> Unit,
    onRefreshDatabaseExplorer: () -> Unit,
    onSetDatabaseExplorerMode: (DatabaseExplorerMode) -> Unit,
    onShowDatabaseTables: () -> Unit,
    onSelectDatabaseTable: (String) -> Unit,
    onUpdateDatabaseQuery: (String) -> Unit,
    onRunDatabaseQuery: () -> Unit,
    onChooseDatabaseImport: () -> Unit,
    onConfirmDatabaseImport: () -> Unit,
    onDismissDatabaseImport: () -> Unit,
    onOpenSqliteExplorer: (ProjectKind) -> Unit,
    onRefreshSqliteExplorer: () -> Unit,
    onSelectSqliteDatabase: (String) -> Unit,
    onUpdateSqliteNewDatabaseName: (String) -> Unit,
    onCreateSqliteDatabase: () -> Unit,
    onSetSqliteTab: (SqliteExplorerTab) -> Unit,
    onShowSqliteTables: () -> Unit,
    onSelectSqliteTable: (String) -> Unit,
    onUpdateSqliteQuery: (String) -> Unit,
    onSetSqliteAllowWrites: (Boolean) -> Unit,
    onRunSqliteQuery: () -> Unit,
    onChooseSqliteImport: () -> Unit,
    onUpdateSqliteImportTargetName: (String) -> Unit,
    onSetSqliteImportReplace: (Boolean) -> Unit,
    onConfirmSqliteImport: () -> Unit,
    onDismissSqliteImport: () -> Unit,
    onRequestSqliteRestoreBackup: (SqliteBackupEntry) -> Unit,
    onConfirmSqliteRestoreBackup: () -> Unit,
    onDismissSqliteRestoreBackup: () -> Unit,
    onCancelSqliteOperation: () -> Unit,
) {
    var route by rememberSaveable { mutableStateOf(CleanRoute.Main) }
    var returnRoute by rememberSaveable { mutableStateOf(CleanRoute.Main) }
    var explorerReturnRoute by rememberSaveable { mutableStateOf(CleanRoute.Project) }
    var selectedGenericRuntimeId by rememberSaveable { mutableStateOf<String?>(null) }
    var destination by rememberSaveable { mutableStateOf(MainDestination.Projects) }
    var projectSection by rememberSaveable { mutableStateOf(ProjectSection.Overview) }
    var selectedProjectId by rememberSaveable { mutableStateOf<String?>("static") }
    var databaseHubProjectKind by rememberSaveable { mutableStateOf(ProjectKind.Static) }
    var openFolderAfterPrepare by rememberSaveable { mutableStateOf(false) }
    var signInForPublishing by rememberSaveable { mutableStateOf(true) }
    val context = LocalContext.current
    var visibleExtensionPackages by remember(context) {
        mutableStateOf(InstalledExtensionShelfPreferences.load(context))
    }
    var customizeInstalledExtensions by rememberSaveable { mutableStateOf(false) }
    val readyProject = projectState as? ProjectWorkspaceState.Ready
    val workspace = readyProject?.workspace
    val selectedProject = projectTemplates.firstOrNull {
        it.id == (selectedProjectId ?: workspace?.kind?.id)
    } ?: projectTemplates.first()
    val serverManagementAvailable = runtimePackState.modules.hasReadyModule(
        KnownLinkoraModules.SERVER_MANAGEMENT,
    )
    val installedMarketplaceItems = marketplaceInstalledItems(
        marketplaceState = marketplaceState,
        runtimePackState = runtimePackState,
    )
    val databaseHubSnapshot = DatabaseProviderHub.build(
        sqliteInspection = runtimePackState.sqlite,
        mariaDbInspection = runtimePackState.mariaDb,
        mariaDbRuntimeState = mariaDbRuntimeState,
        catalog = (marketplaceState as? MarketplaceUiState.Ready)?.catalog,
        installedPackageNames = installedMarketplaceItems.map { it.packageName }.toSet(),
        discoveredProviders = (marketplaceState as? MarketplaceUiState.Ready)
            ?.discoveredProviders
            .orEmpty(),
        valkeyInspection = runtimePackState.valkey,
        valkeyRuntimeState = valkeyRuntimeState,
    )
    val allInstalledExtensions = installedMarketplaceItems.filter {
        it.type == MarketplaceModuleType.Extension
    }
    val visibleInstalledExtensions = visibleExtensionPackages?.let { selectedPackages ->
        allInstalledExtensions.filter { it.packageName in selectedPackages }
    } ?: allInstalledExtensions

    fun openRuntimeManager(from: CleanRoute) {
        returnRoute = from
        route = CleanRoute.RuntimeManager
    }

    fun openPcControl(from: CleanRoute) {
        returnRoute = from
        route = CleanRoute.PcControl
    }

    fun openDatabaseHub(from: CleanRoute) {
        returnRoute = from
        workspace?.kind?.let { databaseHubProjectKind = it }
        route = CleanRoute.DatabaseHub
    }

    LaunchedEffect(appMode) {
        if (appMode == null) onSelectAppMode(AppMode.Standalone)
    }

    LaunchedEffect(route, authState) {
        if (route == CleanRoute.WebSignIn && authState is AuthUiState.SignedIn) {
            if (signInForPublishing) {
                onLoadPublish()
                route = CleanRoute.ManagedPublish
            } else {
                destination = MainDestination.Settings
                route = CleanRoute.Main
            }
        }
    }

    LaunchedEffect(projectState, openFolderAfterPrepare) {
        if (openFolderAfterPrepare && projectState is ProjectWorkspaceState.Ready) {
            openFolderAfterPrepare = false
            route = CleanRoute.Project
            onOpenFiles()
        }
    }

    LaunchedEffect(serverManagementAvailable, route) {
        if (!serverManagementAvailable && route == CleanRoute.PcControl) {
            route = returnRoute
        }
    }

    BackHandler(enabled = route != CleanRoute.Main || destination != MainDestination.Projects) {
        when (route) {
            CleanRoute.Main -> destination = MainDestination.Projects
            CleanRoute.Project -> route = CleanRoute.Main
            CleanRoute.ProjectPicker -> route = CleanRoute.Main
            CleanRoute.WebSignIn -> {
                projectSection = ProjectSection.Publish
                route = CleanRoute.Project
            }
            CleanRoute.Preview -> route = CleanRoute.Project
            CleanRoute.ManagedPublish,
            CleanRoute.StandalonePublish,
            -> {
                projectSection = ProjectSection.Publish
                route = CleanRoute.Project
            }
            CleanRoute.RuntimeManager -> route = returnRoute
            CleanRoute.PcControl -> route = returnRoute
            CleanRoute.DatabaseHub -> route = returnRoute
            CleanRoute.DatabaseExplorer -> route = explorerReturnRoute
            CleanRoute.SqliteExplorer -> route = explorerReturnRoute
            CleanRoute.ValkeyExplorer -> route = explorerReturnRoute
            CleanRoute.NginxControl -> route = returnRoute
            CleanRoute.GenericRuntimeControl -> route = returnRoute
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LinkoraTheme.colors.canvas,
        contentColor = LinkoraTheme.colors.textPrimary,
    ) {
        when (route) {
            CleanRoute.Preview -> workspace?.let {
                ProjectPreviewScreen(
                    workspace = it,
                    onBack = { route = CleanRoute.Project },
                )
            }

            CleanRoute.RuntimeManager -> {
                RuntimeManagerScreen(
                    packState = runtimePackState,
                    downloadState = runtimeDownloadState,
                    runningPackIds = buildSet {
                        if (nodeRuntimeState.isRunning) add("node")
                        if (phpRuntimeState.isRunning) add("php")
                        if (mariaDbRuntimeState.isRunning) add("mariadb")
                        if (valkeyRuntimeState.isRunning) add("valkey")
                        if (nginxRuntimeState.isRunning) add("nginx")
                        if (connectorState is TunnelConnectorState.Running) add("connector")
                    },
                    discoveredProviders = (marketplaceState as? MarketplaceUiState.Ready)
                        ?.discoveredProviders
                        .orEmpty(),
                    genericRuntimes = genericRuntimes.values.toList(),
                    onOpenGenericRuntime = { runtimeId ->
                        selectedGenericRuntimeId = runtimeId
                        returnRoute = CleanRoute.RuntimeManager
                        onRefreshGenericRuntime(runtimeId)
                        route = CleanRoute.GenericRuntimeControl
                    },
                    genericExtensions = genericExtensions,
                    onApproveExtensionCapabilities = onApproveExtensionCapabilities,
                    onRevokeExtensionAccess = onRevokeExtensionAccess,
                    onBack = { route = returnRoute },
                    onDownload = onDownloadRuntime,
                    onCancel = onCancelRuntimeDownload,
                    onInstall = onInstallRuntime,
                    onRemoveInstaller = onRemoveRuntimeInstaller,
                    pcControlState = pcControlState,
                    onOpenPcControl = { openPcControl(CleanRoute.RuntimeManager) },
                    onOpenProvider = { provider ->
                        onOpenInstalledProvider(
                            MarketplaceInstalledItem(
                                id = provider.id,
                                name = provider.name,
                                packageName = provider.packageName,
                                version = provider.version,
                                type = provider.type,
                                status = "Installed",
                                openAction = provider.openAction,
                                summary = provider.summary,
                            ),
                        )
                    },
                )
            }

            CleanRoute.PcControl -> PcControlSettingsScreen(
                state = pcControlState,
                onBack = { route = returnRoute },
                onSetEnabled = onSetPcControlEnabled,
                onReconnect = onReconnectPcControl,
                onConfigurePersistence = onConfigurePcControlPersistence,
                onOpenPairing = { onOpenPcControlPairing(true) },
                onClosePairing = onClosePcControlPairing,
                onRevokePanelSession = onRevokePanelSession,
                onRevokeAllPanelSessions = onRevokeAllPanelSessions,
                onRotateTls = onRotatePcControlTls,
                onSetRequireBrowserPairing = onSetRequireBrowserPairing,
                onSetUseHttps = onSetUseHttps,
            )

            CleanRoute.DatabaseHub -> {
                DatabaseHubScreen(
                    snapshot = databaseHubSnapshot,
                    selectedProjectKind = databaseHubProjectKind,
                    activeProjectKind = workspace?.kind,
                    mariaDbRuntimeState = mariaDbRuntimeState,
                    valkeyRuntimeState = valkeyRuntimeState,
                    installingMarketplaceIds = marketplaceInstallingIds,
                    onBack = { route = returnRoute },
                    onSelectProjectKind = { databaseHubProjectKind = it },
                    onOpenSqlite = { kind ->
                        explorerReturnRoute = CleanRoute.DatabaseHub
                        onOpenSqliteExplorer(kind)
                        route = CleanRoute.SqliteExplorer
                    },
                    onStartMariaDb = onStartMariaDb,
                    onRestartMariaDb = onRestartMariaDb,
                    onStopMariaDb = onStopMariaDb,
                    onOpenMariaDbExplorer = {
                        explorerReturnRoute = CleanRoute.DatabaseHub
                        onRefreshDatabaseExplorer()
                        route = CleanRoute.DatabaseExplorer
                    },
                    onStartValkey = onStartValkey,
                    onRestartValkey = onRestartValkey,
                    onStopValkey = onStopValkey,
                    onOpenValkeyExplorer = {
                        explorerReturnRoute = CleanRoute.DatabaseHub
                        onRefreshValkeyExplorer()
                        route = CleanRoute.ValkeyExplorer
                    },
                    onInstallMarketplaceListing = { listing ->
                        marketplaceRuntimeId(listing, runtimePackState)?.let { runtimeId ->
                            onDownloadRuntime(runtimeId)
                            openRuntimeManager(CleanRoute.DatabaseHub)
                        } ?: onInstallMarketplace(listing)
                    },
                    onOpenMarketplace = {
                        destination = MainDestination.Marketplace
                        route = CleanRoute.Main
                    },
                    onOpenRuntimeManager = { openRuntimeManager(CleanRoute.DatabaseHub) },
                    onOpenExternalProvider = { provider ->
                        onOpenInstalledProvider(
                            MarketplaceInstalledItem(
                                id = provider.id,
                                name = provider.displayName,
                                packageName = provider.packageName,
                                version = provider.version,
                                type = MarketplaceModuleType.Runtime,
                                status = "Ready",
                                openAction = provider.openAction,
                                summary = provider.statusSummary,
                            ),
                        )
                    },
                )
            }

            CleanRoute.DatabaseExplorer -> {
                DatabaseExplorerScreen(
                    state = databaseExplorerState,
                    onBack = { route = explorerReturnRoute },
                    onRefresh = onRefreshDatabaseExplorer,
                    onSetMode = onSetDatabaseExplorerMode,
                    onShowTables = onShowDatabaseTables,
                    onSelectTable = onSelectDatabaseTable,
                    onUpdateQuery = onUpdateDatabaseQuery,
                    onRunQuery = onRunDatabaseQuery,
                    onChooseSqlImport = onChooseDatabaseImport,
                    onConfirmSqlImport = onConfirmDatabaseImport,
                    onDismissSqlImport = onDismissDatabaseImport,
                )
            }

            CleanRoute.ValkeyExplorer -> {
                top.linkora.mobile.ui.database.ValkeyExplorerScreen(
                    runtimeState = valkeyRuntimeState,
                    state = valkeyExplorerState,
                    onBack = { route = explorerReturnRoute },
                    onRefresh = onRefreshValkeyExplorer,
                    onSetMode = onSetValkeyExplorerMode,
                    onInspectKey = onInspectValkeyKey,
                    onClearSelection = onClearValkeySelection,
                    onSetKey = onSetValkeyKey,
                    onDeleteKey = onDeleteValkeyKey,
                    onUpdateCommand = onUpdateValkeyCommand,
                    onRunCommand = onRunValkeyCommand,
                )
            }

            CleanRoute.NginxControl -> {
                top.linkora.mobile.ui.nginx.NginxControlScreen(
                    runtimeState = nginxRuntimeState,
                    controlState = nginxControlState,
                    onBack = { route = returnRoute },
                    onRefresh = onRefreshNginx,
                    onStart = onStartNginx,
                    onRestart = onRestartNginx,
                    onStop = onStopNginx,
                    onUpdateSettings = onUpdateNginxSettings,
                    onUpdateConfigDraft = onUpdateNginxConfigDraft,
                    onTestConfig = onTestNginxConfig,
                    onSaveCustomConfig = onSaveNginxCustomConfig,
                    onResetDefaultConfig = onResetNginxDefaultConfig,
                )
            }

            CleanRoute.GenericRuntimeControl -> {
                val activeInstance = selectedGenericRuntimeId?.let { genericRuntimes[it] }
                if (activeInstance != null) {
                    val runtimeId = activeInstance.runtime.descriptor.id
                    top.linkora.mobile.ui.platform.GenericRuntimeControlScreen(
                        instance = activeInstance,
                        onBack = { route = returnRoute },
                        onRefresh = { onRefreshGenericRuntime(runtimeId) },
                        onStart = { onStartGenericRuntime(runtimeId) },
                        onStop = { onStopGenericRuntime(runtimeId) },
                        onSaveSettings = { settings -> onSaveGenericRuntimeSettings(runtimeId, settings) },
                        onInvokeAction = { actionId -> onInvokeGenericRuntimeAction(runtimeId, actionId) },
                    )
                } else {
                    route = returnRoute
                }
            }

            CleanRoute.SqliteExplorer -> {
                SqliteExplorerScreen(
                    state = sqliteExplorerState,
                    onBack = { route = explorerReturnRoute },
                    onRefresh = onRefreshSqliteExplorer,
                    onOpenRuntimeManager = { openRuntimeManager(CleanRoute.SqliteExplorer) },
                    onSelectDatabase = onSelectSqliteDatabase,
                    onUpdateNewDatabaseName = onUpdateSqliteNewDatabaseName,
                    onCreateDatabase = onCreateSqliteDatabase,
                    onSetTab = onSetSqliteTab,
                    onShowAllTables = onShowSqliteTables,
                    onSelectTable = onSelectSqliteTable,
                    onUpdateQuery = onUpdateSqliteQuery,
                    onSetAllowWrites = onSetSqliteAllowWrites,
                    onRunQuery = onRunSqliteQuery,
                    onChooseSqlImport = onChooseSqliteImport,
                    onUpdateImportTargetName = onUpdateSqliteImportTargetName,
                    onSetImportReplace = onSetSqliteImportReplace,
                    onConfirmSqlImport = onConfirmSqliteImport,
                    onDismissSqlImport = onDismissSqliteImport,
                    onRequestRestoreBackup = onRequestSqliteRestoreBackup,
                    onConfirmRestoreBackup = onConfirmSqliteRestoreBackup,
                    onDismissRestoreBackup = onDismissSqliteRestoreBackup,
                    onCancelOperation = onCancelSqliteOperation,
                )
            }

            CleanRoute.ManagedPublish -> PublishScreen(
                state = publishState,
                connectorState = connectorState,
                onClaimHostname = onClaimHostname,
                onConnectHostname = { hostname ->
                    if (runtimePackState.connector.state == RuntimePackState.Ready) {
                        onConnectHostname(hostname)
                    } else {
                        openRuntimeManager(CleanRoute.ManagedPublish)
                    }
                },
                onRetry = onLoadPublish,
                onStopConnector = onStopConnector,
                onBack = {
                    projectSection = ProjectSection.Publish
                    route = CleanRoute.Project
                },
            )

            CleanRoute.StandalonePublish -> StandalonePublishScreen(
                connectorState = connectorState,
                connectorReady = runtimePackState.connector.state == RuntimePackState.Ready,
                hostingAccess = hostingAccess,
                localNetworkUrl = localNetworkUrl,
                onSelectHostingAccess = onSelectHostingAccess,
                onConnect = onConnectOwnDomain,
                onInstallConnector = { openRuntimeManager(CleanRoute.StandalonePublish) },
                onStopConnector = onStopConnector,
                onBack = {
                    projectSection = ProjectSection.Publish
                    route = CleanRoute.Project
                },
            )

            else -> Scaffold(
                containerColor = LinkoraTheme.colors.canvas,
                topBar = {
                    if (route != CleanRoute.Main || destination != MainDestination.Marketplace) {
                        CleanAppBar(
                            route = route,
                            destination = destination,
                            onBack = {
                                route = when (route) {
                                    CleanRoute.Project -> CleanRoute.Main
                                    CleanRoute.ProjectPicker -> CleanRoute.Main
                                    CleanRoute.WebSignIn -> CleanRoute.Project
                                    else -> CleanRoute.Main
                                }
                            },
                            onOpenDatabases = { openDatabaseHub(CleanRoute.Main) },
                            onAddProject = { route = CleanRoute.ProjectPicker },
                        )
                    }
                },
                bottomBar = {
                    if (route in setOf(CleanRoute.Main, CleanRoute.Project)) {
                        CleanBottomNavigation(
                            selected = if (route == CleanRoute.Project) {
                                MainDestination.Projects
                            } else {
                                destination
                            },
                            onSelect = {
                                destination = it
                                route = CleanRoute.Main
                            },
                        )
                    }
                },
            ) { scaffoldPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(scaffoldPadding),
                ) {
                    when (route) {
                        CleanRoute.Main -> when (destination) {
                            MainDestination.Projects -> CleanProjectsScreen(
                                projectState = projectState,
                                nodeRuntimeState = nodeRuntimeState,
                                phpRuntimeState = phpRuntimeState,
                                mariaDbRuntimeState = mariaDbRuntimeState,
                                valkeyRuntimeState = valkeyRuntimeState,
                                nginxRuntimeState = nginxRuntimeState,
                                runtimePackState = runtimePackState,
                                localNetworkUrl = localNetworkUrl,
                                serverManagementAvailable = serverManagementAvailable,
                                pcControlState = pcControlState,
                                databaseHubSnapshot = databaseHubSnapshot,
                                discoveredV2Runtimes = (marketplaceState as? MarketplaceUiState.Ready)
                                    ?.discoveredProviders
                                    .orEmpty()
                                    .filter { it.type == MarketplaceModuleType.Runtime },
                                installedExtensions = visibleInstalledExtensions,
                                installedExtensionCount = allInstalledExtensions.size,
                                onOpenProject = {
                                    projectSection = ProjectSection.Overview
                                    route = CleanRoute.Project
                                },
                                onOpenProjectLogs = {
                                    projectSection = ProjectSection.Logs
                                    route = CleanRoute.Project
                                },
                                onPreviewProject = { route = CleanRoute.Preview },
                                onStartProject = {
                                    when (workspace?.kind) {
                                        ProjectKind.Node -> onStartNode()
                                        ProjectKind.Php -> onStartPhp()
                                        ProjectKind.Static -> route = CleanRoute.Preview
                                        null -> Unit
                                    }
                                },
                                onStopProject = {
                                    when (workspace?.kind) {
                                        ProjectKind.Node -> onStopNode()
                                        ProjectKind.Php -> onStopPhp()
                                        ProjectKind.Static, null -> Unit
                                    }
                                },
                                onToggleMariaDb = { enable ->
                                    if (enable) onStartMariaDb() else onStopMariaDb()
                                },
                                onToggleValkey = { enable ->
                                    if (enable) onStartValkey() else onStopValkey()
                                },
                                onToggleNginx = { enable ->
                                    if (enable) onStartNginx() else onStopNginx()
                                },
                                onOpenNginx = {
                                    returnRoute = CleanRoute.Main
                                    onRefreshNginx()
                                    route = CleanRoute.NginxControl
                                },
                                onOpenDatabases = { openDatabaseHub(CleanRoute.Main) },
                                onOpenExternalDatabaseProvider = { provider ->
                                    onOpenInstalledProvider(
                                        MarketplaceInstalledItem(
                                            id = provider.id,
                                            name = provider.displayName,
                                            packageName = provider.packageName,
                                            version = provider.version,
                                            type = MarketplaceModuleType.Runtime,
                                            status = "Ready",
                                            openAction = provider.openAction,
                                            summary = provider.statusSummary,
                                        ),
                                    )
                                },
                                onOpenV2Runtime = { provider ->
                                    onOpenInstalledProvider(
                                        MarketplaceInstalledItem(
                                            id = provider.id,
                                            name = provider.name,
                                            packageName = provider.packageName,
                                            version = provider.version,
                                            type = provider.type,
                                            status = "Installed",
                                            openAction = provider.openAction,
                                            summary = provider.summary,
                                        ),
                                    )
                                },
                                onNewProject = { route = CleanRoute.ProjectPicker },
                                onOpenFolder = {
                                    openFolderAfterPrepare = true
                                    route = CleanRoute.ProjectPicker
                                },
                                onRetryProject = onRetryProject,
                                onSetPcControlEnabled = onSetPcControlEnabled,
                                onOpenPcControl = { openPcControl(CleanRoute.Main) },
                                onOpenExtension = { item ->
                                    if (item.id == KnownLinkoraModules.SERVER_MANAGEMENT) {
                                        openPcControl(CleanRoute.Main)
                                    } else {
                                        onOpenInstalledProvider(item)
                                    }
                                },
                                onCustomizeExtensions = { customizeInstalledExtensions = true },
                                onOpenModules = { destination = MainDestination.Marketplace },
                            )
                            MainDestination.Marketplace -> MarketplaceScreen(
                                state = marketplaceState,
                                installed = marketplaceInstalledItems(
                                    marketplaceState = marketplaceState,
                                    runtimePackState = runtimePackState,
                                ),
                                installableIds = marketplaceInstallableIds(
                                    marketplaceState = marketplaceState,
                                    runtimePackState = runtimePackState,
                                ),
                                installingIds = marketplaceInstallingIds,
                                onRefresh = onRefreshMarketplace,
                                onInstall = { listing ->
                                    marketplaceRuntimeId(listing, runtimePackState)?.let { runtimeId ->
                                        onDownloadRuntime(runtimeId)
                                        openRuntimeManager(CleanRoute.Main)
                                    } ?: onInstallMarketplace(listing)
                                },
                                onOpen = { listing, item ->
                                    if (
                                        listing.id == KnownLinkoraModules.SERVER_MANAGEMENT ||
                                        item.id == KnownLinkoraModules.SERVER_MANAGEMENT
                                    ) {
                                        openPcControl(CleanRoute.Main)
                                    } else {
                                        onOpenMarketplace(listing, item)
                                    }
                                },
                                onOpenInstalled = { item ->
                                    if (item.id == KnownLinkoraModules.SERVER_MANAGEMENT) {
                                        openPcControl(CleanRoute.Main)
                                    } else {
                                        onOpenInstalledProvider(item)
                                    }
                                },
                            )
                            MainDestination.Activity -> CleanProjectListScreen(
                                activeWorkspace = workspace,
                                nodeRuntimeState = nodeRuntimeState,
                                phpRuntimeState = phpRuntimeState,
                                mariaDbRuntimeState = mariaDbRuntimeState,
                                valkeyRuntimeState = valkeyRuntimeState,
                                nginxRuntimeState = nginxRuntimeState,
                                connectorState = connectorState,
                                runtimePackState = runtimePackState,
                                pcControlState = pcControlState,
                                standaloneV2Runtimes = run {
                                    val dbPkgs = databaseHubSnapshot.readyProviders
                                        .filter {
                                            it.id != DatabaseProviderHub.PROVIDER_SQLITE &&
                                                it.id != DatabaseProviderHub.PROVIDER_MARIADB &&
                                                it.id != DatabaseProviderHub.PROVIDER_VALKEY
                                        }
                                        .map { it.packageName }
                                        .toSet()
                                    (marketplaceState as? MarketplaceUiState.Ready)
                                        ?.discoveredProviders
                                        .orEmpty()
                                        .filter { it.type == MarketplaceModuleType.Runtime && it.packageName !in dbPkgs }
                                },
                                onOpenV2Runtime = { provider ->
                                    onOpenInstalledProvider(
                                        MarketplaceInstalledItem(
                                            id = provider.id,
                                            name = provider.name,
                                            packageName = provider.packageName,
                                            version = provider.version,
                                            type = provider.type,
                                            status = "Installed",
                                            openAction = provider.openAction,
                                            summary = provider.summary,
                                        ),
                                    )
                                },
                                onSelectProject = { kind ->
                                    selectedProjectId = kind.id
                                    if (projectNeedsRuntime(kind.id, runtimePackState)) {
                                        openRuntimeManager(CleanRoute.Main)
                                    } else {
                                        onPrepareProject(kind.id)
                                        projectSection = ProjectSection.Overview
                                        route = CleanRoute.Project
                                    }
                                },
                                onNewProject = { route = CleanRoute.ProjectPicker },
                                onOpenFolder = {
                                    openFolderAfterPrepare = true
                                    route = CleanRoute.ProjectPicker
                                },
                            )
                            MainDestination.Settings -> CleanSettingsScreen(
                                themeMode = themeMode,
                                onSelectThemeMode = onSelectThemeMode,
                                authState = authState,
                                runtimePackState = runtimePackState,
                                discoveredProviders = (marketplaceState as? MarketplaceUiState.Ready)
                                    ?.discoveredProviders
                                    .orEmpty(),
                                appUpdateState = appUpdateState,
                                pcControlState = pcControlState,
                                onOpenRuntimes = { openRuntimeManager(CleanRoute.Main) },
                                onOpenPcControl = { openPcControl(CleanRoute.Main) },
                                onOpenProvider = { provider ->
                                    onOpenInstalledProvider(
                                        MarketplaceInstalledItem(
                                            id = provider.id,
                                            name = provider.name,
                                            packageName = provider.packageName,
                                            version = provider.version,
                                            type = provider.type,
                                            status = "Installed",
                                            openAction = provider.openAction,
                                            summary = provider.summary,
                                        ),
                                    )
                                },
                                onSignIn = {
                                    signInForPublishing = false
                                    onSelectAppMode(AppMode.LinkoraManaged)
                                    route = CleanRoute.WebSignIn
                                },
                                onSignOut = onSignOut,
                                onCheckForAppUpdate = onCheckForAppUpdate,
                                onDownloadAppUpdate = onDownloadAppUpdate,
                                onCancelAppUpdate = onCancelAppUpdate,
                                onInstallAppUpdate = onInstallAppUpdate,
                            )
                        }

                        CleanRoute.ProjectPicker -> CleanProjectPickerScreen(
                            selectedProjectId = selectedProjectId,
                            runtimePackState = runtimePackState,
                            openFolderAfterPrepare = openFolderAfterPrepare,
                            onSelectProject = { selectedProjectId = it.id },
                            onContinue = {
                                if (projectNeedsRuntime(selectedProjectId, runtimePackState)) {
                                    openRuntimeManager(CleanRoute.ProjectPicker)
                                } else {
                                    onPrepareProject(requireNotNull(selectedProjectId))
                                    if (!openFolderAfterPrepare) route = CleanRoute.Project
                                }
                            },
                        )

                        CleanRoute.WebSignIn -> WebSignInScreen(
                            selectedProject = selectedProject,
                            runtimePackState = runtimePackState,
                            authState = authState,
                            projectState = projectState,
                            onStartSignIn = onStartSignIn,
                            onReopenBrowser = onReopenBrowser,
                            onCancelSignIn = {
                                onCancelSignIn()
                                route = if (signInForPublishing) {
                                    CleanRoute.Project
                                } else {
                                    CleanRoute.Main
                                }
                            },
                            onSignOut = onSignOut,
                            onRetryProject = onRetryProject,
                            onOpenWorkspace = {
                                if (signInForPublishing) {
                                    onLoadPublish()
                                    route = CleanRoute.ManagedPublish
                                } else {
                                    destination = MainDestination.Settings
                                    route = CleanRoute.Main
                                }
                            },
                            onChangeProject = { route = CleanRoute.ProjectPicker },
                        )

                        CleanRoute.Project -> workspace?.let {
                            CleanProjectScreen(
                                workspace = it,
                                notice = readyProject.notice,
                                section = projectSection,
                                hostingAccess = hostingAccess,
                                localNetworkUrl = localNetworkUrl,
                                authState = authState,
                                connectorState = connectorState,
                                nodeRuntimeState = nodeRuntimeState,
                                phpRuntimeState = phpRuntimeState,
                                mariaDbRuntimeState = mariaDbRuntimeState,
                                valkeyRuntimeState = valkeyRuntimeState,
                                projectRuntimePackState = when (it.kind) {
                                    ProjectKind.Static -> RuntimePackState.Ready
                                    ProjectKind.Node -> runtimePackState.node.state
                                    ProjectKind.Php -> runtimePackState.php.state
                                },
                                mariaDbPackState = runtimePackState.mariaDb.state,
                                valkeyPackState = runtimePackState.valkey.state,
                                sqlitePackState = runtimePackState.sqlite.state,
                                dynamicDatabaseProviders = databaseHubSnapshot.readyProviders.filter { provider ->
                                    provider.id != DatabaseProviderHub.PROVIDER_SQLITE &&
                                        provider.id != DatabaseProviderHub.PROVIDER_MARIADB &&
                                        provider.id != DatabaseProviderHub.PROVIDER_VALKEY
                                },
                                onSectionChange = { projectSection = it },
                                onPreview = { route = CleanRoute.Preview },
                                onOpenFiles = onOpenFiles,
                                onUpdateLaunchCommand = onUpdateLaunchCommand,
                                onSelectHostingAccess = onSelectHostingAccess,
                                onUseLinkora = {
                                    onSelectAppMode(AppMode.LinkoraManaged)
                                    if (authState is AuthUiState.SignedIn) {
                                        onLoadPublish()
                                        route = CleanRoute.ManagedPublish
                                    } else {
                                        signInForPublishing = true
                                        route = CleanRoute.WebSignIn
                                    }
                                },
                                connectorReady = runtimePackState.connector.state == RuntimePackState.Ready,
                                onConnectOwnDomain = onConnectOwnDomain,
                                onInstallConnector = { openRuntimeManager(CleanRoute.Project) },
                                onStopConnector = onStopConnector,
                                onStartNode = onStartNode,
                                onRestartNode = onRestartNode,
                                onStopNode = onStopNode,
                                onInstallNodeDependencies = onInstallNodeDependencies,
                                onStartPhp = onStartPhp,
                                onRestartPhp = onRestartPhp,
                                onStopPhp = onStopPhp,
                                onStartMariaDb = onStartMariaDb,
                                onRestartMariaDb = onRestartMariaDb,
                                onStopMariaDb = onStopMariaDb,
                                onStartValkey = onStartValkey,
                                onOpenValkeyExplorer = {
                                    explorerReturnRoute = CleanRoute.Project
                                    onRefreshValkeyExplorer()
                                    route = CleanRoute.ValkeyExplorer
                                },
                                onOpenDatabaseExplorer = {
                                    explorerReturnRoute = CleanRoute.Project
                                    onRefreshDatabaseExplorer()
                                    route = CleanRoute.DatabaseExplorer
                                },
                                onOpenSqliteExplorer = {
                                    explorerReturnRoute = CleanRoute.Project
                                    onOpenSqliteExplorer(it.kind)
                                    route = CleanRoute.SqliteExplorer
                                },
                                onOpenExternalDatabaseProvider = { provider ->
                                    onOpenInstalledProvider(
                                        MarketplaceInstalledItem(
                                            id = provider.id,
                                            name = provider.displayName,
                                            packageName = provider.packageName,
                                            version = provider.version,
                                            type = MarketplaceModuleType.Runtime,
                                            status = "Ready",
                                            openAction = provider.openAction,
                                            summary = provider.statusSummary,
                                        ),
                                    )
                                },
                                onManageRuntimes = { openRuntimeManager(CleanRoute.Project) },
                            )
                        }

                        else -> Unit
                    }
                }
            }
        }
    }
    if (customizeInstalledExtensions) {
        InstalledExtensionShelfDialog(
            extensions = allInstalledExtensions,
            selectedPackages = visibleExtensionPackages,
            onSave = { selectedPackages ->
                InstalledExtensionShelfPreferences.save(context, selectedPackages)
                visibleExtensionPackages = selectedPackages
                customizeInstalledExtensions = false
            },
            onDismiss = { customizeInstalledExtensions = false },
        )
    }
}

private fun marketplaceInstalledItems(
    marketplaceState: MarketplaceUiState,
    runtimePackState: RuntimePackUiState,
): List<MarketplaceInstalledItem> {
    val legacyRuntimes = MarketplaceRuntimeBridge.installedRuntimePackItems(runtimePackState)
    val legacyModules = runtimePackState.modules.map { inspection ->
        val descriptor = inspection.descriptor
        val moduleId = descriptor?.id ?: inspection.packageName
        MarketplaceInstalledItem(
            id = moduleId,
            name = descriptor?.name ?: inspection.packageName,
            packageName = inspection.packageName,
            version = descriptor?.version.orEmpty(),
            type = if (descriptor?.kind?.wireValue == "runtime") {
                MarketplaceModuleType.Runtime
            } else {
                MarketplaceModuleType.Extension
            },
            status = inspection.state.name,
            openAction = if (moduleId == KnownLinkoraModules.SERVER_MANAGEMENT) {
                "linkora.internal.pc_control"
            } else {
                null
            },
        )
    }
    val v2Providers = (marketplaceState as? MarketplaceUiState.Ready)
        ?.let { ready ->
            ready.discoveredProviders.map { provider ->
                val listing = ready.catalog.modules.firstOrNull {
                    it.id == provider.id || it.packageName == provider.packageName
                }
                MarketplaceInstalledItem(
                    id = provider.id,
                    name = provider.name,
                    packageName = provider.packageName,
                    version = provider.version,
                    type = provider.type,
                    status = "Installed",
                    iconUrl = listing?.iconUrl,
                    openAction = provider.openAction ?: listing?.openAction,
                    summary = provider.summary.ifBlank { listing?.summary.orEmpty() },
                )
            }
        }
        .orEmpty()
    return (legacyRuntimes + legacyModules + v2Providers)
        .distinctBy { it.packageName to it.id }
        .sortedBy { it.name.lowercase() }
}

private fun marketplaceInstallableIds(
    marketplaceState: MarketplaceUiState,
    runtimePackState: RuntimePackUiState,
): Set<String> = MarketplaceRuntimeBridge.installableIds(
    marketplaceState = marketplaceState,
    runtimePackState = runtimePackState,
)

/**
 * Compatibility bridge for the existing signed runtime-pack installer.
 * Marketplace metadata must exactly match the release already trusted by that path.
 */
private fun marketplaceRuntimeId(
    listing: MarketplaceListing,
    runtimePackState: RuntimePackUiState,
): String? = MarketplaceRuntimeBridge.resolveRuntimeId(
    listing = listing,
    runtimePackState = runtimePackState,
)

@Composable
private fun CleanAppBar(
    route: CleanRoute,
    destination: MainDestination,
    onBack: () -> Unit,
    onOpenDatabases: () -> Unit,
    onAddProject: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .height(64.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (route == CleanRoute.Main) {
                Image(
                    painter = painterResource(R.drawable.ic_linkora_wordmark),
                    contentDescription = "Linkora",
                    colorFilter = ColorFilter.tint(LinkoraTheme.colors.textPrimary),
                    modifier = Modifier.size(width = 112.dp, height = 34.dp),
                )
                Spacer(modifier = Modifier.weight(1f))
                if (destination == MainDestination.Projects || destination == MainDestination.Activity) {
                    IconButton(onClick = onOpenDatabases) {
                        Icon(Icons.Rounded.Storage, contentDescription = "Databases")
                    }
                    IconButton(onClick = onAddProject) {
                        Icon(Icons.Rounded.Add, contentDescription = "New project")
                    }
                }
            } else {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Text(
                    text = when (route) {
                        CleanRoute.Project -> "Project"
                        CleanRoute.ProjectPicker -> "New project"
                        CleanRoute.WebSignIn -> "Linkora sign in"
                        else -> "Linkora"
                    },
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun CleanBottomNavigation(
    selected: MainDestination,
    onSelect: (MainDestination) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(62.dp)
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            CleanNavigationItem(
                label = "Server",
                icon = Icons.Rounded.HomeWork,
                selected = selected == MainDestination.Projects,
                onClick = { onSelect(MainDestination.Projects) },
                modifier = Modifier.weight(1f),
            )
            CleanNavigationItem(
                label = "Projects",
                icon = Icons.Rounded.Code,
                selected = selected == MainDestination.Activity,
                onClick = { onSelect(MainDestination.Activity) },
                modifier = Modifier.weight(1f),
            )
            CleanNavigationItem(
                label = "Modules",
                icon = Icons.Rounded.Storefront,
                selected = selected == MainDestination.Marketplace,
                onClick = { onSelect(MainDestination.Marketplace) },
                modifier = Modifier.weight(1f),
            )
            CleanNavigationItem(
                label = "System",
                icon = Icons.Rounded.Settings,
                selected = selected == MainDestination.Settings,
                onClick = { onSelect(MainDestination.Settings) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CleanNavigationItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .height(50.dp)
            .clickable(onClick = onClick),
        color = if (selected) LinkoraTheme.colors.brandSoft else Color.Transparent,
        contentColor = if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = label,
                modifier = Modifier.padding(top = 2.dp),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SystemSectionLabel(
    label: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, start = 2.dp, end = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label.uppercase(),
            color = LinkoraTheme.colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                modifier = Modifier.clickable(onClick = onAction),
                color = LinkoraTheme.colors.brand,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SystemTelemetryTile(
    label: String,
    value: String,
    highlight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text(
                text = label.uppercase(),
                color = LinkoraTheme.colors.textSecondary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
            )
            Text(
                text = value,
                modifier = Modifier.padding(top = 3.dp),
                color = if (highlight) LinkoraTheme.colors.success else LinkoraTheme.colors.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CleanProjectsScreen(
    projectState: ProjectWorkspaceState,
    nodeRuntimeState: NodeRuntimeState,
    phpRuntimeState: PhpRuntimeState,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    nginxRuntimeState: top.linkora.mobile.nginx.NginxRuntimeState = top.linkora.mobile.nginx.NginxRuntimeState(),
    runtimePackState: RuntimePackUiState,
    localNetworkUrl: String?,
    serverManagementAvailable: Boolean,
    pcControlState: PcControlUiState,
    databaseHubSnapshot: DatabaseHubSnapshot,
    discoveredV2Runtimes: List<top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider>,
    installedExtensions: List<MarketplaceInstalledItem>,
    installedExtensionCount: Int,
    onOpenProject: () -> Unit,
    onOpenProjectLogs: () -> Unit,
    onPreviewProject: () -> Unit,
    onStartProject: () -> Unit,
    onStopProject: () -> Unit,
    onToggleMariaDb: (Boolean) -> Unit,
    onToggleValkey: (Boolean) -> Unit = {},
    onToggleNginx: (Boolean) -> Unit = {},
    onOpenNginx: () -> Unit = {},
    onOpenDatabases: () -> Unit,
    onOpenExternalDatabaseProvider: (top.linkora.mobile.database.DatabaseProviderCard) -> Unit,
    onOpenV2Runtime: (top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider) -> Unit,
    onNewProject: () -> Unit,
    onOpenFolder: () -> Unit,
    onRetryProject: () -> Unit,
    onSetPcControlEnabled: (Boolean) -> Unit,
    onOpenPcControl: () -> Unit,
    onOpenExtension: (MarketplaceInstalledItem) -> Unit,
    onCustomizeExtensions: () -> Unit,
    onOpenModules: () -> Unit,
) {
    val workspace = (projectState as? ProjectWorkspaceState.Ready)?.workspace
    val running = when (workspace?.kind) {
        ProjectKind.Static -> true
        ProjectKind.Node -> nodeRuntimeState.isRunning
        ProjectKind.Php -> phpRuntimeState.isRunning
        null -> phpRuntimeState.isRunning || nodeRuntimeState.isRunning
    }
    val memoryMb = when (workspace?.kind) {
        ProjectKind.Node -> nodeRuntimeState.memoryMb
        ProjectKind.Php -> phpRuntimeState.memoryMb
        else -> phpRuntimeState.memoryMb ?: nodeRuntimeState.memoryMb
    }
    val context = LocalContext.current
    val homePrefs = remember(context) { context.getSharedPreferences("linkora_ui_prefs", android.content.Context.MODE_PRIVATE) }
    var runtimesExpanded by rememberSaveable {
        mutableStateOf(homePrefs.getBoolean("home_runtimes_expanded", true))
    }
    val portLabel = when {
        !running -> "Idle"
        workspace != null -> ":${workspace.localUrl.substringAfterLast(':').substringBefore('/')}"
        phpRuntimeState.isRunning -> ":8787"
        nodeRuntimeState.isRunning -> ":3000"
        else -> "Running"
    }
    val lanHost = pcControlState.lanAddress
        ?: localNetworkUrl?.removePrefix("http://")?.substringBefore(':')
    val lanShort = lanHost?.let { host ->
        val parts = host.split('.')
        if (parts.size == 4) ".${parts[2]}.${parts[3]}" else host
    } ?: "Local"
    val mariaDbReady = runtimePackState.mariaDb.state == RuntimePackState.Ready
    val mariaDbHost = mariaDbRuntimeState.credentials?.host ?: "127.0.0.1"
    val mariaDbPort = mariaDbRuntimeState.credentials?.port ?: 3307
    val valkeyReady = runtimePackState.valkey.state == RuntimePackState.Ready
    val nginxReady = runtimePackState.nginx.state == RuntimePackState.Ready
    val dynamicDbProviders = databaseHubSnapshot.readyProviders.filter { provider ->
        provider.id != DatabaseProviderHub.PROVIDER_SQLITE &&
            provider.id != DatabaseProviderHub.PROVIDER_MARIADB &&
            provider.id != DatabaseProviderHub.PROVIDER_VALKEY
    }
    val dynamicDbPackages = dynamicDbProviders.map { it.packageName }.toSet()
    val standaloneV2Runtimes = discoveredV2Runtimes.filter { it.packageName !in dynamicDbPackages }
    val dbCapable = databaseHubSnapshot.readyProviders.isNotEmpty()
    val hasServices = serverManagementAvailable || mariaDbReady || valkeyReady || nginxReady || dynamicDbProviders.isNotEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SystemTelemetryTile(
                    label = "Server",
                    value = portLabel,
                    highlight = running,
                    modifier = Modifier.weight(1f),
                )
                SystemTelemetryTile(
                    label = "Process RAM",
                    value = memoryMb?.let { "$it MB" } ?: "--",
                    modifier = Modifier.weight(1f),
                )
                SystemTelemetryTile(
                    label = "LAN IP",
                    value = lanShort,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            SystemSectionLabel(
                label = "Active Project",
                actionLabel = if (workspace != null) "Inspect ›" else null,
                onAction = if (workspace != null) onOpenProject else null,
            )
        }
        item {
            when (projectState) {
                ProjectWorkspaceState.Preparing -> CleanMessagePanel("Preparing workspace...")
                is ProjectWorkspaceState.Error -> CleanMessagePanel(
                    message = projectState.message,
                    action = "Retry",
                    onAction = onRetryProject,
                )
                is ProjectWorkspaceState.Ready -> CleanProjectCard(
                    workspace = projectState.workspace,
                    running = running,
                    dbCapable = dbCapable && projectState.workspace.kind != ProjectKind.Static,
                    onOpen = onOpenProject,
                    onStart = onStartProject,
                    onStop = onStopProject,
                    onPreview = onPreviewProject,
                    onLogs = onOpenProjectLogs,
                    onDatabase = onOpenDatabases,
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onNewProject),
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = LinkoraTheme.colors.brand)
                        Text("New project", modifier = Modifier.padding(start = 6.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onOpenFolder),
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = LinkoraTheme.colors.textSecondary)
                        Text("Open folder", modifier = Modifier.padding(start = 6.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (hasServices) {
            item {
                SystemSectionLabel(
                    label = "Services",
                    actionLabel = if (serverManagementAvailable) "Panel ›" else null,
                    onAction = if (serverManagementAvailable) onOpenPcControl else null,
                )
            }
            item {
                CleanListGroup {
                    if (serverManagementAvailable) {
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.DevicesOther,
                            title = "LAN Panel",
                            subtitle = pcControlState.lanAddress?.let { "$it:${pcControlState.lanPort}" }
                                ?: if (pcControlState.enabled) pcControlState.transportState else "Stopped",
                            checked = pcControlState.enabled,
                            onCheckedChange = onSetPcControlEnabled,
                            onClick = onOpenPcControl,
                            last = !mariaDbReady && !valkeyReady && !nginxReady && dynamicDbProviders.isEmpty(),
                        )
                    }
                    if (mariaDbReady) {
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.Storage,
                            title = "MariaDB 13.0",
                            subtitle = if (mariaDbRuntimeState.isRunning) "$mariaDbHost:$mariaDbPort · Running" else "Stopped",
                            checked = mariaDbRuntimeState.isRunning,
                            onCheckedChange = onToggleMariaDb,
                            onClick = onOpenDatabases,
                            last = !valkeyReady && !nginxReady && dynamicDbProviders.isEmpty(),
                        )
                    }
                    if (valkeyReady) {
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.Storage,
                            title = "Valkey 9.2",
                            subtitle = if (valkeyRuntimeState.isRunning) "${valkeyRuntimeState.endpoint} · Running" else "Stopped",
                            checked = valkeyRuntimeState.isRunning,
                            onCheckedChange = onToggleValkey,
                            onClick = onOpenDatabases,
                            last = !nginxReady && dynamicDbProviders.isEmpty(),
                        )
                    }
                    if (nginxReady) {
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.Public,
                            title = "Nginx 1.30",
                            subtitle = if (nginxRuntimeState.isRunning) "${nginxRuntimeState.endpoint} · Running" else "Stopped",
                            checked = nginxRuntimeState.isRunning,
                            onCheckedChange = onToggleNginx,
                            onClick = onOpenNginx,
                            last = dynamicDbProviders.isEmpty(),
                        )
                    }
                    dynamicDbProviders.forEachIndexed { index, provider ->
                        val isQa = provider.packageName.endsWith(".qa")
                        val ver = provider.version.removePrefix("v")
                        CleanActionRow(
                            icon = Icons.Rounded.Storage,
                            title = if (isQa) "${provider.displayName} (QA)" else provider.displayName,
                            subtitle = buildString {
                                append(provider.model.label)
                                append(" · v")
                                append(ver)
                                if (isQa) append(" · QA")
                            },
                            value = if (provider.openAction != null) "Open" else "Ready",
                            onClick = {
                                if (provider.openAction != null) {
                                    onOpenExternalDatabaseProvider(provider)
                                } else {
                                    onOpenDatabases()
                                }
                            },
                            last = index == dynamicDbProviders.lastIndex,
                        )
                    }
                }
            }
        }
        if (standaloneV2Runtimes.isNotEmpty()) {
            item {
                SystemSectionLabel(
                    label = "Runtimes (${standaloneV2Runtimes.size})",
                    actionLabel = if (runtimesExpanded) "Collapse" else "Expand",
                    onAction = {
                        runtimesExpanded = !runtimesExpanded
                        homePrefs.edit().putBoolean("home_runtimes_expanded", runtimesExpanded).apply()
                    },
                )
            }
            if (runtimesExpanded) {
                item {
                    CleanListGroup {
                        standaloneV2Runtimes.forEachIndexed { index, provider ->
                            val ver = provider.version.removePrefix("v").ifBlank { "2" }
                            val isQa = provider.packageName.endsWith(".qa")
                            CleanActionRow(
                                icon = Icons.Rounded.Code,
                                title = if (isQa) "${provider.name} (QA)" else provider.name,
                                subtitle = if (isQa) "v$ver · QA · Ready" else "v$ver · Ready",
                                value = if (provider.openAction != null) "Open" else "Ready",
                                onClick = {
                                    if (provider.openAction != null) {
                                        onOpenV2Runtime(provider)
                                    }
                                },
                                last = index == standaloneV2Runtimes.lastIndex,
                            )
                        }
                    }
                }
            }
        }
        if (installedExtensionCount > 0) {
            item {
                SystemSectionLabel(
                    label = "Extensions",
                    actionLabel = "Edit",
                    onAction = onCustomizeExtensions,
                )
            }
            if (installedExtensions.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onCustomizeExtensions),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Text(
                            "No pinned extensions · Tap to edit",
                            color = LinkoraTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            } else {
                item {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val columns = if (maxWidth >= 320.dp) 4 else 3
                        val gap = 8.dp
                        val tileWidth = (maxWidth - gap * (columns - 1)) / columns
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            itemsIndexed(
                                items = installedExtensions,
                                key = { _, extension -> extension.packageName },
                            ) { _, extension ->
                                CleanInstalledExtensionTile(
                                    extension = extension,
                                    tileWidth = tileWidth,
                                    onClick = { if (extension.openAction != null) onOpenExtension(extension) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!hasServices && standaloneV2Runtimes.isEmpty() && installedExtensionCount == 0) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenModules),
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Core HTML mode · No modules", color = LinkoraTheme.colors.textSecondary, fontSize = 12.sp)
                        Text("+ Modules ›", color = LinkoraTheme.colors.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanServiceToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    last: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(34.dp),
                color = if (checked) LinkoraTheme.colors.successSoft else LinkoraTheme.colors.actionSurface,
                contentColor = if (checked) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                shape = RoundedCornerShape(8.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    modifier = Modifier.padding(top = 1.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
        if (!last) HorizontalDivider(color = LinkoraTheme.colors.border)
    }
}

@Composable
private fun InstalledExtensionShelfDialog(
    extensions: List<MarketplaceInstalledItem>,
    selectedPackages: Set<String>?,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var pendingSelection by remember(extensions, selectedPackages) {
        mutableStateOf(selectedPackages ?: extensions.map { it.packageName }.toSet())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pinned extensions") },
        text = {
            Column(modifier = Modifier.heightIn(max = 380.dp)) {
                if (extensions.isEmpty()) {
                    Text(
                        "No installed extensions.",
                        modifier = Modifier.padding(top = 12.dp),
                        color = LinkoraTheme.colors.textSecondary,
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = extensions,
                            key = { extension -> extension.packageName },
                        ) { extension ->
                            val checked = extension.packageName in pendingSelection
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .clickable {
                                        pendingSelection = if (checked) {
                                            pendingSelection - extension.packageName
                                        } else {
                                            pendingSelection + extension.packageName
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MarketplaceModuleIcon(
                                    iconUrl = extension.iconUrl,
                                    fallback = Icons.Rounded.Extension,
                                    modifier = Modifier.size(36.dp),
                                    containerColor = LinkoraTheme.colors.actionSurface,
                                    tint = LinkoraTheme.colors.textSecondary,
                                    contentDescription = extension.name,
                                    imagePadding = 8.dp,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                Text(
                                    extension.name,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 10.dp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                )
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        pendingSelection = if (isChecked) {
                                            pendingSelection + extension.packageName
                                        } else {
                                            pendingSelection - extension.packageName
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(pendingSelection) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun CleanInstalledExtensionTile(
    extension: MarketplaceInstalledItem,
    tileWidth: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .width(tileWidth)
            .clickable(enabled = extension.openAction != null, onClick = onClick),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MarketplaceModuleIcon(
                iconUrl = extension.iconUrl,
                fallback = if (extension.type == MarketplaceModuleType.Runtime) {
                    Icons.Rounded.Code
                } else {
                    Icons.Rounded.Extension
                },
                modifier = Modifier.size(40.dp),
                containerColor = LinkoraTheme.colors.actionSurface,
                tint = LinkoraTheme.colors.textSecondary,
                contentDescription = extension.name,
                imagePadding = 9.dp,
                shape = RoundedCornerShape(9.dp),
            )
            Text(
                compactExtensionTileLabel(extension.name),
                modifier = Modifier.padding(top = 6.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
            )
        }
    }
}

private fun compactExtensionTileLabel(name: String): String {
    val cleaned = name
        .removePrefix("Linkora ")
        .removeSuffix(" Extension")
        .removeSuffix(" HTTP Inspector")
        .removeSuffix(" Management")
        .trim()
    return when {
        cleaned.equals("Backup & Snapshots", ignoreCase = true) -> "Snapshots"
        cleaned.isBlank() -> name
        else -> cleaned
    }
}

@Composable
private fun CleanProjectCard(
    workspace: ProjectWorkspace,
    running: Boolean,
    dbCapable: Boolean,
    onOpen: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onPreview: () -> Unit,
    onLogs: () -> Unit,
    onDatabase: () -> Unit,
) {
    val context = LocalContext.current
    val shortAddress = workspace.localUrl.removePrefix("http://")
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(38.dp),
                    color = LinkoraTheme.colors.brandSoft,
                    contentColor = LinkoraTheme.colors.brand,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = when (workspace.kind) {
                                ProjectKind.Static -> "HTML"
                                ProjectKind.Node -> "NODE"
                                ProjectKind.Php -> "PHP"
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                ) {
                    Text(
                        workspace.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Row(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clickable {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as? android.content.ClipboardManager
                                clipboard?.setPrimaryClip(
                                    android.content.ClipData.newPlainText("Linkora URL", workspace.localUrl),
                                )
                                android.widget.Toast.makeText(
                                    context,
                                    "Copied $shortAddress",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = shortAddress,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = LinkoraTheme.colors.textSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                        )
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy local address",
                            modifier = Modifier.size(13.dp),
                            tint = LinkoraTheme.colors.textSecondary,
                        )
                    }
                }
                CleanStatusBadge(if (running) "Running" else "Stopped", running)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val isStatic = workspace.kind == ProjectKind.Static
                Surface(
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 44.dp)
                        .clickable(onClick = if (running && !isStatic) onStop else onStart),
                    color = if (running && !isStatic) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.brandButton,
                    contentColor = if (running && !isStatic) LinkoraTheme.colors.brand else LinkoraTheme.colors.onBrandButton,
                    shape = RoundedCornerShape(8.dp),
                    border = if (running && !isStatic) BorderStroke(1.dp, LinkoraTheme.colors.brand) else null,
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when {
                                isStatic -> "Preview"
                                running -> "Stop"
                                else -> "Start"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (!isStatic) {
                    CompactInlineAction("Preview", onPreview, Modifier.weight(1f))
                }
                CompactInlineAction("Logs", onLogs, Modifier.weight(1f))
                if (dbCapable) {
                    CompactInlineAction("DB", onDatabase, Modifier.weight(0.85f))
                }
            }
        }
    }
}

@Composable
private fun CompactInlineAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clickable(onClick = onClick),
        color = LinkoraTheme.colors.actionSurface,
        contentColor = LinkoraTheme.colors.textPrimary,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Box(
            modifier = Modifier.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CleanProjectPickerScreen(
    selectedProjectId: String?,
    runtimePackState: RuntimePackUiState,
    openFolderAfterPrepare: Boolean,
    onSelectProject: (ProjectTemplate) -> Unit,
    onContinue: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SystemSectionLabel(
                if (openFolderAfterPrepare) "Select project runtime" else "Select template",
            )
        }
        projectTemplates.filter { it.available }.forEach { template ->
            item(key = template.id) {
                val selected = selectedProjectId == template.id
                val ready = !projectNeedsRuntime(template.id, runtimePackState)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selected,
                            onClick = { onSelectProject(template) },
                            role = Role.RadioButton,
                        ),
                    color = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            modifier = Modifier.size(38.dp),
                            color = if (selected) LinkoraTheme.colors.surface else LinkoraTheme.colors.brandSoft,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    template.code,
                                    color = LinkoraTheme.colors.brand,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 11.dp),
                        ) {
                            Text(template.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text(
                                when (template.id) {
                                    "static" -> "Built-in · Static HTTP"
                                    "node" -> if (ready) "Node 24 · Ready" else "Node 24 · Install required"
                                    "php" -> if (ready) "PHP 8.4 · Ready" else "PHP 8.4 · Install required"
                                    else -> template.description
                                },
                                modifier = Modifier.padding(top = 2.dp),
                                color = LinkoraTheme.colors.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = LinkoraTheme.colors.brand,
                                unselectedColor = LinkoraTheme.colors.borderStrong,
                            ),
                        )
                    }
                }
            }
        }
        item {
            ActionButton(
                label = when {
                    selectedProjectId == null -> "Select template"
                    projectNeedsRuntime(selectedProjectId, runtimePackState) -> "Install runtime"
                    openFolderAfterPrepare -> "Choose folder"
                    else -> "Create project"
                },
                onClick = onContinue,
                enabled = selectedProjectId != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun CleanProjectListScreen(
    activeWorkspace: ProjectWorkspace?,
    nodeRuntimeState: NodeRuntimeState,
    phpRuntimeState: PhpRuntimeState,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    nginxRuntimeState: top.linkora.mobile.nginx.NginxRuntimeState = top.linkora.mobile.nginx.NginxRuntimeState(),
    connectorState: TunnelConnectorState,
    runtimePackState: RuntimePackUiState,
    pcControlState: PcControlUiState,
    standaloneV2Runtimes: List<top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider>,
    onOpenV2Runtime: (top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider) -> Unit,
    onSelectProject: (ProjectKind) -> Unit,
    onNewProject: () -> Unit,
    onOpenFolder: () -> Unit,
) {
    val context = LocalContext.current
    val workspaces = remember(activeWorkspace, runtimePackState) {
        ProjectWorkspaceManager(context).inspectAllWorkspaces()
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterTab by rememberSaveable { mutableStateOf("all") } // all | web | runtimes
    val query = searchQuery.trim()
    val filteredWorkspaces = workspaces.filter { inspected ->
        filterTab != "runtimes" && (
            query.isEmpty() ||
                inspected.workspace.name.contains(query, ignoreCase = true) ||
                inspected.workspace.kind.id.contains(query, ignoreCase = true) ||
                inspected.workspace.localUrl.contains(query, ignoreCase = true)
            )
    }
    val filteredRuntimes = standaloneV2Runtimes.filter { provider ->
        filterTab != "web" && (
            query.isEmpty() ||
                provider.name.contains(query, ignoreCase = true) ||
                provider.packageName.contains(query, ignoreCase = true)
            )
    }
    val showMariaDb = runtimePackState.mariaDb.state == RuntimePackState.Ready || mariaDbRuntimeState.isRunning
    val showValkey = runtimePackState.valkey.state == RuntimePackState.Ready || valkeyRuntimeState.isRunning
    val showNginx = runtimePackState.nginx.state == RuntimePackState.Ready || nginxRuntimeState.isRunning
    val showConnector = runtimePackState.connector.state == RuntimePackState.Ready || connectorState !is TunnelConnectorState.Stopped
    val showPanel = runtimePackState.modules.hasReadyModule(KnownLinkoraModules.SERVER_MANAGEMENT) &&
        (pcControlState.enabled || pcControlState.transportState == "listening")
    val hasDaemons = showMariaDb || showValkey || showNginx || showConnector || showPanel

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SystemSectionLabel(
                label = "Projects",
                actionLabel = "+ New",
                onAction = onNewProject,
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search projects & runtimes", fontSize = 13.sp) },
                    shape = RoundedCornerShape(9.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "all" to "All",
                        "web" to "Web (${workspaces.size})",
                        "runtimes" to "Runtimes (${standaloneV2Runtimes.size})",
                    ).forEach { (id, label) ->
                        val selected = filterTab == id
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable { filterTab = id },
                            color = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.surface,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border,
                            ),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (filteredWorkspaces.isNotEmpty()) {
            item {
                CleanListGroup {
                    filteredWorkspaces.forEachIndexed { index, inspected ->
                        val ws = inspected.workspace
                        val runtimeReady = when (ws.kind) {
                            ProjectKind.Static -> true
                            ProjectKind.Node -> runtimePackState.node.state == RuntimePackState.Ready
                            ProjectKind.Php -> runtimePackState.php.state == RuntimePackState.Ready
                        }
                        val isRunning = when (ws.kind) {
                            ProjectKind.Static -> inspected.isActive
                            ProjectKind.Node -> nodeRuntimeState.isRunning
                            ProjectKind.Php -> phpRuntimeState.isRunning
                        }
                        val badge = when (ws.kind) {
                            ProjectKind.Static -> "HTML"
                            ProjectKind.Node -> "NODE"
                            ProjectKind.Php -> "PHP"
                        }
                        val statusText = when {
                            !runtimeReady -> "Install"
                            isRunning -> "Running"
                            inspected.isActive -> "Active"
                            else -> "Stopped"
                        }
                        val statusColor = when {
                            !runtimeReady -> LinkoraTheme.colors.brand
                            isRunning -> LinkoraTheme.colors.success
                            inspected.isActive -> LinkoraTheme.colors.textPrimary
                            else -> LinkoraTheme.colors.textSecondary
                        }
                        val subtitle = buildString {
                            append(ws.localUrl.removePrefix("http://"))
                            inspected.storageBytes?.takeIf { it > 0L }?.let { bytes ->
                                append(" · ")
                                append(formatDownloadSize(bytes))
                            } ?: run {
                                append(" · ")
                                append(if (ws.isStarter) "Starter" else "Custom")
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectProject(ws.kind) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    modifier = Modifier.size(38.dp),
                                    color = if (isRunning) LinkoraTheme.colors.successSoft else if (inspected.isActive) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.actionSurface,
                                    contentColor = if (isRunning) LinkoraTheme.colors.success else if (inspected.isActive) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                                    shape = RoundedCornerShape(9.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            badge,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f).padding(horizontal = 11.dp)) {
                                    Text(
                                        ws.name,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        subtitle,
                                        modifier = Modifier.padding(top = 2.dp),
                                        color = LinkoraTheme.colors.textSecondary,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    statusText,
                                    color = statusColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (index < filteredWorkspaces.lastIndex) {
                                HorizontalDivider(color = LinkoraTheme.colors.border)
                            }
                        }
                    }
                }
            }
        }
        if (filteredRuntimes.isNotEmpty()) {
            item { SystemSectionLabel("Standalone Runtimes") }
            item {
                CleanListGroup {
                    filteredRuntimes.forEachIndexed { index, provider ->
                        val ver = provider.version.removePrefix("v").ifBlank { "2" }
                        val isQa = provider.packageName.endsWith(".qa")
                        CleanActionRow(
                            icon = Icons.Rounded.Code,
                            title = if (isQa) "${provider.name} (QA)" else provider.name,
                            subtitle = if (isQa) "v$ver · QA · Ready" else "v$ver · Ready",
                            value = if (provider.openAction != null) "Open" else "Ready",
                            onClick = {
                                if (provider.openAction != null) {
                                    onOpenV2Runtime(provider)
                                }
                            },
                            last = index == filteredRuntimes.lastIndex,
                        )
                    }
                }
            }
        }
        if (filteredWorkspaces.isEmpty() && filteredRuntimes.isEmpty()) {
            item {
                CleanMessagePanel(
                    message = if (query.isNotEmpty()) "No projects or runtimes match \"$query\"." else "No items in this view.",
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onNewProject),
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = LinkoraTheme.colors.brand)
                        Text("New project", modifier = Modifier.padding(start = 6.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onOpenFolder),
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = LinkoraTheme.colors.textSecondary)
                        Text("Open folder", modifier = Modifier.padding(start = 6.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (hasDaemons) {
            item { SystemSectionLabel("Background Daemons") }
            item {
                CleanListGroup {
                    if (showMariaDb) {
                        val mariaDbHost = mariaDbRuntimeState.credentials?.host ?: "127.0.0.1"
                        val mariaDbPort = mariaDbRuntimeState.credentials?.port ?: 3307
                        CleanActivityRow(
                            icon = Icons.Rounded.Storage,
                            title = "MariaDB",
                            message = if (mariaDbRuntimeState.isRunning) "$mariaDbHost:$mariaDbPort" else "Stopped",
                            status = if (mariaDbRuntimeState.isRunning) "Running" else "Stopped",
                            active = mariaDbRuntimeState.isRunning,
                            last = !showValkey && !showConnector && !showPanel,
                        )
                    }
                    if (showValkey) {
                        CleanActivityRow(
                            icon = Icons.Rounded.Storage,
                            title = "Valkey",
                            message = if (valkeyRuntimeState.isRunning) valkeyRuntimeState.endpoint else "Stopped",
                            status = if (valkeyRuntimeState.isRunning) "Running" else "Stopped",
                            active = valkeyRuntimeState.isRunning,
                            last = !showNginx && !showConnector && !showPanel,
                        )
                    }
                    if (showNginx) {
                        CleanActivityRow(
                            icon = Icons.Rounded.Public,
                            title = "Nginx",
                            message = if (nginxRuntimeState.isRunning) nginxRuntimeState.endpoint else "Stopped",
                            status = if (nginxRuntimeState.isRunning) "Running" else "Stopped",
                            active = nginxRuntimeState.isRunning,
                            last = !showConnector && !showPanel,
                        )
                    }
                    if (showConnector) {
                        val connectorMessage = when (connectorState) {
                            is TunnelConnectorState.Starting -> "Connecting ${connectorState.hostname}"
                            is TunnelConnectorState.Running -> connectorState.hostname
                            is TunnelConnectorState.Reconnecting -> "Reconnecting ${connectorState.hostname}"
                            is TunnelConnectorState.Error -> connectorState.message
                            TunnelConnectorState.Stopped -> "Disconnected"
                        }
                        CleanActivityRow(
                            icon = Icons.Rounded.Public,
                            title = "Public Connector",
                            message = connectorMessage,
                            status = if (connectorState is TunnelConnectorState.Running) "Running" else "Stopped",
                            active = connectorState is TunnelConnectorState.Running,
                            last = !showPanel,
                        )
                    }
                    if (showPanel) {
                        val scheme = if (pcControlState.useHttps) "https" else "http"
                        val address = pcControlState.lanAddress?.let { "$scheme://$it:${pcControlState.lanPort}" }
                        CleanActivityRow(
                            icon = Icons.Rounded.DevicesOther,
                            title = "LAN Panel",
                            message = address ?: pcControlState.transportState,
                            status = if (pcControlState.transportState == "listening") "Listening" else "Starting",
                            active = pcControlState.transportState == "listening",
                            last = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanActivityRow(
    icon: ImageVector,
    title: String,
    message: String,
    status: String,
    active: Boolean,
    last: Boolean = false,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(34.dp),
                color = if (active) LinkoraTheme.colors.successSoft else LinkoraTheme.colors.actionSurface,
                contentColor = if (active) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                shape = RoundedCornerShape(8.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    message,
                    modifier = Modifier.padding(top = 1.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                status,
                color = if (active) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (!last) HorizontalDivider(color = LinkoraTheme.colors.border)
    }
}

@Composable
private fun CleanSettingsScreen(
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    authState: AuthUiState,
    runtimePackState: RuntimePackUiState,
    discoveredProviders: List<top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider>,
    appUpdateState: AppUpdateState,
    pcControlState: PcControlUiState,
    onOpenRuntimes: () -> Unit,
    onOpenPcControl: () -> Unit,
    onOpenProvider: (top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onCheckForAppUpdate: () -> Unit,
    onDownloadAppUpdate: () -> Unit,
    onCancelAppUpdate: () -> Unit,
    onInstallAppUpdate: () -> Unit,
) {
    var showUpdateDialog by rememberSaveable { mutableStateOf(false) }
    val v2Runtimes = discoveredProviders.filter { it.type == MarketplaceModuleType.Runtime }
    val v2Extensions = discoveredProviders.filter { it.type == MarketplaceModuleType.Extension }
    val hasServerMgmt = runtimePackState.modules.hasReadyModule(KnownLinkoraModules.SERVER_MANAGEMENT)
    val installedV1Runtimes = listOf(
        Triple("Node.js", Icons.Rounded.Code, runtimePackState.node),
        Triple("PHP", Icons.Rounded.Terminal, runtimePackState.php),
        Triple("MariaDB", Icons.Rounded.Storage, runtimePackState.mariaDb),
        Triple("SQLite", Icons.Rounded.Storage, runtimePackState.sqlite),
        Triple("Public Connector", Icons.Rounded.Public, runtimePackState.connector),
    ).filter { it.third.state != RuntimePackState.Missing }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SystemSectionLabel("Appearance") }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeMode.entries.forEach { option ->
                        val selected = option == themeMode
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelectThemeMode(option) },
                                ),
                            color = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.actionSurface,
                            contentColor = if (selected) LinkoraTheme.colors.brandOnSoft else LinkoraTheme.colors.textPrimary,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border,
                            ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = option.label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (installedV1Runtimes.isNotEmpty() || v2Runtimes.isNotEmpty()) {
            item {
                SystemSectionLabel(
                    label = "Runtimes",
                    actionLabel = "Manage ›",
                    onAction = onOpenRuntimes,
                )
            }
            item {
                CleanListGroup {
                    installedV1Runtimes.forEachIndexed { index, (name, icon, inspection) ->
                        CleanSettingsRow(
                            icon = icon,
                            title = name,
                            subtitle = if (inspection.state == RuntimePackState.Ready) {
                                "${inspection.spec.runtimeVersion} · arm64-v8a"
                            } else {
                                inspection.message
                            },
                            value = runtimeLabel(inspection.state),
                            onClick = onOpenRuntimes,
                            last = index == installedV1Runtimes.lastIndex && v2Runtimes.isEmpty(),
                        )
                    }
                    v2Runtimes.forEachIndexed { index, provider ->
                        CleanSettingsRow(
                            icon = Icons.Rounded.Code,
                            title = provider.name,
                            subtitle = "${provider.version.ifBlank { "v2" }} · ${provider.packageName}",
                            value = if (provider.openAction != null) "Open" else "Ready",
                            onClick = if (provider.openAction != null) {
                                { onOpenProvider(provider) }
                            } else {
                                null
                            },
                            last = index == v2Runtimes.lastIndex,
                        )
                    }
                }
            }
        }
        if (hasServerMgmt || v2Extensions.isNotEmpty()) {
            item { SystemSectionLabel("Extensions") }
            item {
                CleanListGroup {
                    if (hasServerMgmt) {
                        CleanSettingsRow(
                            icon = Icons.Rounded.DevicesOther,
                            title = "Server Management",
                            subtitle = pcControlState.lanAddress?.let { "$it:${pcControlState.lanPort}" }
                                ?: pcControlState.statusLabel,
                            value = pcControlState.statusLabel,
                            onClick = onOpenPcControl,
                            last = v2Extensions.isEmpty(),
                        )
                    }
                    v2Extensions.forEachIndexed { index, provider ->
                        CleanSettingsRow(
                            icon = Icons.Rounded.Extension,
                            title = provider.name,
                            subtitle = "${provider.version.ifBlank { "v2" }} · ${provider.packageName}",
                            value = if (provider.openAction != null) "Open" else "Ready",
                            onClick = if (provider.openAction != null) {
                                { onOpenProvider(provider) }
                            } else {
                                null
                            },
                            last = index == v2Extensions.lastIndex,
                        )
                    }
                }
            }
        }
        item { SystemSectionLabel("Account") }
        item {
            val signedIn = authState as? AuthUiState.SignedIn
            CleanListGroup {
                CleanSettingsRow(
                    icon = Icons.Rounded.AccountCircle,
                    title = signedIn?.session?.email ?: "Not signed in",
                    subtitle = if (signedIn == null) "Optional · Hostname publishing" else "Linkora hostname ready",
                    value = if (signedIn == null) "Sign in" else "Sign out",
                    onClick = if (signedIn == null) onSignIn else onSignOut,
                    last = true,
                )
            }
        }
        item { SystemSectionLabel("Host") }
        item {
            CleanListGroup {
                CleanSettingsRow(
                    icon = Icons.Rounded.SystemUpdateAlt,
                    title = "Updates",
                    subtitle = appUpdateState.message,
                    value = appUpdateLabel(appUpdateState),
                    onClick = { showUpdateDialog = true },
                )
                CleanSettingsRow(
                    icon = Icons.Rounded.Notifications,
                    title = "Runtime notification",
                    subtitle = "Foreground status bar",
                    value = "On",
                    onClick = null,
                )
                CleanSettingsRow(
                    icon = Icons.Rounded.Info,
                    title = "Version",
                    subtitle = "arm64-v8a · Android",
                    value = appUpdateState.currentVersion,
                    onClick = null,
                    last = true,
                )
            }
        }
    }

    if (showUpdateDialog) {
        AppUpdateDialog(
            state = appUpdateState,
            onCheck = onCheckForAppUpdate,
            onDownload = onDownloadAppUpdate,
            onCancelDownload = onCancelAppUpdate,
            onInstall = onInstallAppUpdate,
            onDismiss = { showUpdateDialog = false },
        )
    }
}

private fun appUpdateLabel(state: AppUpdateState): String = when (state.phase) {
    AppUpdatePhase.Idle -> "Check"
    AppUpdatePhase.Checking -> "Checking"
    AppUpdatePhase.UpToDate -> "Current"
    AppUpdatePhase.Available -> "Available"
    AppUpdatePhase.Downloading -> state.progress?.let { "${(it * 100).toInt()}%" } ?: "Downloading"
    AppUpdatePhase.ReadyToInstall -> "Install"
    AppUpdatePhase.Installing -> "Installing"
    AppUpdatePhase.Failed -> "Retry"
}

@Composable
private fun AppUpdateDialog(
    state: AppUpdateState,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val primaryAction: (() -> Unit)? = when (state.phase) {
        AppUpdatePhase.Idle,
        AppUpdatePhase.UpToDate,
        AppUpdatePhase.Failed,
        -> onCheck
        AppUpdatePhase.Available -> onDownload
        AppUpdatePhase.Downloading -> onCancelDownload
        AppUpdatePhase.ReadyToInstall -> onInstall
        AppUpdatePhase.Checking,
        AppUpdatePhase.Installing,
        -> null
    }
    val primaryLabel = when (state.phase) {
        AppUpdatePhase.Idle -> "Check now"
        AppUpdatePhase.Checking -> "Checking"
        AppUpdatePhase.UpToDate -> "Check again"
        AppUpdatePhase.Available -> "Download update"
        AppUpdatePhase.Downloading -> "Cancel download"
        AppUpdatePhase.ReadyToInstall -> "Install update"
        AppUpdatePhase.Installing -> "Opening installer"
        AppUpdatePhase.Failed -> "Try again"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Linkora updates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Installed version ${state.currentVersion}",
                    color = LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
                state.release?.takeIf {
                    state.phase in setOf(
                        AppUpdatePhase.Available,
                        AppUpdatePhase.Downloading,
                        AppUpdatePhase.ReadyToInstall,
                        AppUpdatePhase.Installing,
                    )
                }?.let { release ->
                    Text(release.title, fontWeight = FontWeight.Bold)
                    if (release.notes.isNotBlank()) {
                        Text(
                            release.notes,
                            color = LinkoraTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 7,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (state.phase == AppUpdatePhase.Checking) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.brand,
                        trackColor = LinkoraTheme.colors.border,
                    )
                }
                if (state.phase == AppUpdatePhase.Downloading) {
                    val progress = state.progress
                    if (progress == null) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.brand,
                            trackColor = LinkoraTheme.colors.border,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.brand,
                            trackColor = LinkoraTheme.colors.border,
                        )
                    }
                }
                Text(
                    state.message,
                    color = if (state.phase == AppUpdatePhase.Failed) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Downloads come from the official GitHub release and are verified before Android opens the installer.",
                    color = LinkoraTheme.colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { primaryAction?.invoke() },
                enabled = primaryAction != null,
                colors = ButtonDefaults.buttonColors(containerColor = LinkoraTheme.colors.brandButton, contentColor = LinkoraTheme.colors.onBrandButton),
            ) {
                Text(primaryLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        containerColor = LinkoraTheme.colors.surface,
        titleContentColor = LinkoraTheme.colors.textPrimary,
        textContentColor = LinkoraTheme.colors.textPrimary,
    )
}

private fun runtimeLabel(state: RuntimePackState): String = when (state) {
    RuntimePackState.Checking -> "Checking"
    RuntimePackState.Ready -> "Ready"
    RuntimePackState.Missing -> "Install"
    RuntimePackState.Invalid -> "Repair"
    RuntimePackState.Incompatible -> "Unavailable"
}

@Composable
private fun CleanProjectScreen(
    workspace: ProjectWorkspace,
    notice: String?,
    section: ProjectSection,
    hostingAccess: HostingAccess,
    localNetworkUrl: String?,
    authState: AuthUiState,
    connectorState: TunnelConnectorState,
    nodeRuntimeState: NodeRuntimeState,
    phpRuntimeState: PhpRuntimeState,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    projectRuntimePackState: RuntimePackState,
    mariaDbPackState: RuntimePackState,
    valkeyPackState: RuntimePackState = RuntimePackState.Missing,
    sqlitePackState: RuntimePackState,
    dynamicDatabaseProviders: List<top.linkora.mobile.database.DatabaseProviderCard>,
    onSectionChange: (ProjectSection) -> Unit,
    onPreview: () -> Unit,
    onOpenFiles: () -> Unit,
    onUpdateLaunchCommand: (String) -> Unit,
    onSelectHostingAccess: (HostingAccess) -> Unit,
    onUseLinkora: () -> Unit,
    connectorReady: Boolean,
    onConnectOwnDomain: (String, String) -> Unit,
    onInstallConnector: () -> Unit,
    onStopConnector: () -> Unit,
    onStartNode: () -> Unit,
    onRestartNode: () -> Unit,
    onStopNode: () -> Unit,
    onInstallNodeDependencies: () -> Unit,
    onStartPhp: () -> Unit,
    onRestartPhp: () -> Unit,
    onStopPhp: () -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onStartValkey: () -> Unit = {},
    onOpenValkeyExplorer: () -> Unit = {},
    onOpenDatabaseExplorer: () -> Unit,
    onOpenSqliteExplorer: () -> Unit,
    onOpenExternalDatabaseProvider: (top.linkora.mobile.database.DatabaseProviderCard) -> Unit,
    onManageRuntimes: () -> Unit,
) {
    val running = when (workspace.kind) {
        ProjectKind.Static -> true
        ProjectKind.Node -> nodeRuntimeState.isRunning
        ProjectKind.Php -> phpRuntimeState.isRunning
    }
    val busy = when (workspace.kind) {
        ProjectKind.Static -> false
        ProjectKind.Node -> nodeRuntimeState.isBusy
        ProjectKind.Php -> phpRuntimeState.isBusy
    }
    val runtimeReady = projectRuntimePackState == RuntimePackState.Ready
    val logs = when (workspace.kind) {
        ProjectKind.Static -> listOf("Static project is available at ${workspace.localUrl}")
        ProjectKind.Node -> nodeRuntimeState.logs
        ProjectKind.Php -> phpRuntimeState.logs
    }
    val memory = when (workspace.kind) {
        ProjectKind.Static -> null
        ProjectKind.Node -> nodeRuntimeState.memoryMb
        ProjectKind.Php -> phpRuntimeState.memoryMb
    }
    val uptime = when (workspace.kind) {
        ProjectKind.Static -> null
        ProjectKind.Node -> nodeRuntimeState.uptimeSeconds
        ProjectKind.Php -> phpRuntimeState.uptimeSeconds
    }
    val startProject = when (workspace.kind) {
        ProjectKind.Static -> onPreview
        ProjectKind.Node -> onStartNode
        ProjectKind.Php -> onStartPhp
    }
    val stopProject = when (workspace.kind) {
        ProjectKind.Static -> ({})
        ProjectKind.Node -> onStopNode
        ProjectKind.Php -> onStopPhp
    }
    val restartProject = when (workspace.kind) {
        ProjectKind.Static -> ({})
        ProjectKind.Node -> onRestartNode
        ProjectKind.Php -> onRestartPhp
    }
    var advancedExpanded by rememberSaveable(workspace.name) { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 18.dp,
            top = 18.dp,
            end = 18.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (workspace.kind) {
                            ProjectKind.Static -> "HTML project"
                            ProjectKind.Node -> "Node.js project"
                            ProjectKind.Php -> "PHP project"
                        },
                        color = LinkoraTheme.colors.textSecondary,
                        fontSize = 13.sp,
                    )
                    Text(
                        workspace.name,
                        modifier = Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
                CleanStatusBadge(if (running) "Running" else "Stopped", running)
            }
        }
        notice?.let { item { CleanMessagePanel(it) } }
        item {
            CleanProjectTabs(selected = section, onSelect = onSectionChange)
        }
        when (section) {
            ProjectSection.Overview -> {
                item {
                    CleanRuntimeBand(
                        workspace = workspace,
                        running = running,
                        busy = busy,
                        runtimeReady = runtimeReady,
                        hostingAccess = hostingAccess,
                        localNetworkUrl = localNetworkUrl,
                        onPrimary = if (running) onPreview else startProject,
                        onStop = stopProject,
                        onManageRuntimes = onManageRuntimes,
                    )
                }
                item {
                    CleanMetricRow(
                        uptime = uptime,
                        memory = memory,
                        runtime = when (workspace.kind) {
                            ProjectKind.Static -> "Built in"
                            ProjectKind.Node -> "Node 24"
                            ProjectKind.Php -> "PHP 8.4"
                        },
                    )
                }
                item { SystemSectionLabel("Workspace") }
                item {
                    val showMariaDb = workspace.kind != ProjectKind.Static && mariaDbPackState == RuntimePackState.Ready
                    val showValkey = workspace.kind != ProjectKind.Static && valkeyPackState == RuntimePackState.Ready
                    val showSqlite = sqlitePackState == RuntimePackState.Ready
                    val visibleDynamicDbs = dynamicDatabaseProviders.filter { it.openAction != null }
                    CleanListGroup {
                        CleanActionRow(
                            icon = Icons.Rounded.Folder,
                            title = "Files",
                            subtitle = workspace.visibleLocation,
                            onClick = onOpenFiles,
                        )
                        CleanActionRow(
                            icon = Icons.Rounded.Terminal,
                            title = "Logs",
                            subtitle = if (logs.isEmpty()) "No output" else "${logs.size} lines",
                            onClick = { onSectionChange(ProjectSection.Logs) },
                            last = !showMariaDb && !showValkey && !showSqlite && visibleDynamicDbs.isEmpty(),
                        )
                        if (showMariaDb) {
                            val mariaDbHost = mariaDbRuntimeState.credentials?.host ?: "127.0.0.1"
                            val mariaDbPort = mariaDbRuntimeState.credentials?.port ?: 3307
                            CleanActionRow(
                                icon = Icons.Rounded.Storage,
                                title = "MariaDB",
                                subtitle = if (mariaDbRuntimeState.isRunning) "$mariaDbHost:$mariaDbPort" else "Stopped",
                                value = if (mariaDbRuntimeState.isRunning) "Explore" else "Start",
                                onClick = if (mariaDbRuntimeState.isRunning) onOpenDatabaseExplorer else onStartMariaDb,
                                last = !showValkey && !showSqlite && visibleDynamicDbs.isEmpty(),
                            )
                        }
                        if (showValkey) {
                            CleanActionRow(
                                icon = Icons.Rounded.Storage,
                                title = "Valkey",
                                subtitle = if (valkeyRuntimeState.isRunning) valkeyRuntimeState.endpoint else "Stopped",
                                value = if (valkeyRuntimeState.isRunning) "Explore" else "Start",
                                onClick = if (valkeyRuntimeState.isRunning) onOpenValkeyExplorer else onStartValkey,
                                last = !showSqlite && visibleDynamicDbs.isEmpty(),
                            )
                        }
                        if (showSqlite) {
                            CleanActionRow(
                                icon = Icons.Rounded.Storage,
                                title = "SQLite",
                                subtitle = "Project databases",
                                value = "Open",
                                onClick = onOpenSqliteExplorer,
                                last = visibleDynamicDbs.isEmpty(),
                            )
                        }
                        visibleDynamicDbs.forEachIndexed { index, provider ->
                            CleanActionRow(
                                icon = Icons.Rounded.Storage,
                                title = provider.displayName,
                                subtitle = "${provider.model.label} · v${provider.version.removePrefix("v")}",
                                value = "Open",
                                onClick = { onOpenExternalDatabaseProvider(provider) },
                                last = index == visibleDynamicDbs.lastIndex,
                            )
                        }
                    }
                }
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded },
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Advanced", fontWeight = FontWeight.Bold)
                            Icon(
                                if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                            )
                        }
                    }
                }
                if (advancedExpanded) {
                    if (workspace.kind != ProjectKind.Static) {
                        item {
                            StartCommandEditor(
                                workspace = workspace,
                                enabled = !running && !busy,
                                onSave = onUpdateLaunchCommand,
                            )
                        }
                    }
                    if (workspace.kind == ProjectKind.Node && workspace.hasDependencies) {
                        item {
                            ActionButton(
                                label = "Check npm packages",
                                onClick = onInstallNodeDependencies,
                                enabled = !running && !busy,
                                modifier = Modifier.fillMaxWidth(),
                                style = ActionStyle.Neutral,
                            )
                        }
                    }
                    if (running && workspace.kind != ProjectKind.Static) {
                        item {
                            ActionButton(
                                label = "Restart project",
                                onClick = restartProject,
                                modifier = Modifier.fillMaxWidth(),
                                style = ActionStyle.Neutral,
                            )
                        }
                    }
                    if (mariaDbRuntimeState.isRunning) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ActionButton(
                                    label = "Restart database",
                                    onClick = onRestartMariaDb,
                                    modifier = Modifier.weight(1f),
                                    style = ActionStyle.Neutral,
                                )
                                ActionButton(
                                    label = "Stop database",
                                    onClick = onStopMariaDb,
                                    modifier = Modifier.weight(1f),
                                    style = ActionStyle.Destructive,
                                )
                            }
                        }
                    }
                }
            }

            ProjectSection.Logs -> item {
                CleanLogsPanel(logs)
            }

            ProjectSection.Publish -> item {
                CleanPublishPanel(
                    hostingAccess = hostingAccess,
                    localNetworkUrl = localNetworkUrl,
                    authState = authState,
                    connectorState = connectorState,
                    onSelectHostingAccess = onSelectHostingAccess,
                    onUseLinkora = onUseLinkora,
                    connectorReady = connectorReady,
                    onConnectOwnDomain = onConnectOwnDomain,
                    onInstallConnector = onInstallConnector,
                    onStopConnector = onStopConnector,
                )
            }
        }
    }
}

@Composable
private fun CleanCommandButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondary: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (secondary) LinkoraTheme.colors.surface else LinkoraTheme.colors.brandButton,
            contentColor = if (secondary) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.onBrandButton,
        ),
        border = if (secondary) BorderStroke(1.dp, LinkoraTheme.colors.borderStrong) else null,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
        Text(label, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
    }
}

@Composable
private fun CleanStatusBadge(label: String, active: Boolean) {
    Surface(
        color = if (active) LinkoraTheme.colors.successSoft else LinkoraTheme.colors.actionSurface,
        contentColor = if (active) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
        shape = RoundedCornerShape(50),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(
                        color = if (active) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                        shape = RoundedCornerShape(50),
                    ),
            )
            Text(
                label,
                modifier = Modifier.padding(start = 6.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CleanMessagePanel(
    message: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(message, color = LinkoraTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
            if (action != null && onAction != null) {
                ActionButton(
                    label = action,
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    style = ActionStyle.Neutral,
                )
            }
        }
    }
}

@Composable
private fun CleanListGroup(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(content = content)
    }
}

@Composable
private fun CleanSettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: String,
    onClick: (() -> Unit)?,
    last: Boolean = false,
) {
    val rowModifier = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    Column(modifier = rowModifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CleanRowIcon(icon)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 11.dp),
            ) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    modifier = Modifier.padding(top = 2.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(value, color = LinkoraTheme.colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        if (!last) HorizontalDivider(color = LinkoraTheme.colors.border)
    }
}

@Composable
private fun CleanActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    value: String? = null,
    last: Boolean = false,
) {
    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CleanRowIcon(icon)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 11.dp),
            ) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(
                    subtitle,
                    modifier = Modifier.padding(top = 2.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (value == null) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = LinkoraTheme.colors.textSecondary)
            } else {
                Surface(
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.borderStrong),
                ) {
                    Text(
                        value,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (!last) HorizontalDivider(color = LinkoraTheme.colors.border)
    }
}

@Composable
private fun CleanRowIcon(icon: ImageVector) {
    Surface(
        modifier = Modifier.size(40.dp),
        color = LinkoraTheme.colors.brandSoft,
        contentColor = LinkoraTheme.colors.brand,
        shape = RoundedCornerShape(7.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
private fun CleanProjectTabs(
    selected: ProjectSection,
    onSelect: (ProjectSection) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.disabledSurface,
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            ProjectSection.entries.forEach { section ->
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clickable { onSelect(section) },
                    color = if (selected == section) LinkoraTheme.colors.surface else Color.Transparent,
                    shape = RoundedCornerShape(5.dp),
                    shadowElevation = if (selected == section) 1.dp else 0.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            section.name,
                            color = if (selected == section) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanRuntimeBand(
    workspace: ProjectWorkspace,
    running: Boolean,
    busy: Boolean,
    runtimeReady: Boolean,
    hostingAccess: HostingAccess,
    localNetworkUrl: String?,
    onPrimary: () -> Unit,
    onStop: () -> Unit,
    onManageRuntimes: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        contentColor = LinkoraTheme.colors.textPrimary,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val bandContext = LocalContext.current
            val displayUrl = when {
                busy -> "Starting..."
                running && hostingAccess == HostingAccess.LocalNetwork ->
                    (localNetworkUrl ?: workspace.localUrl)
                running || runtimeReady -> workspace.localUrl
                else -> "Runtime not installed"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayUrl.removePrefix("http://"),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (displayUrl.startsWith("http")) {
                    IconButton(
                        onClick = {
                            val clipboard = bandContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as? android.content.ClipboardManager
                            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Linkora URL", displayUrl))
                            android.widget.Toast.makeText(bandContext, "Copied $displayUrl", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "Copy address",
                            tint = LinkoraTheme.colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = if (runtimeReady) onPrimary else onManageRuntimes,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinkoraTheme.colors.brandButton,
                        contentColor = LinkoraTheme.colors.onBrandButton,
                    ),
                ) {
                    Icon(
                        when {
                            !runtimeReady -> Icons.Rounded.Cloud
                            running -> Icons.AutoMirrored.Rounded.OpenInNew
                            else -> Icons.Rounded.PlayArrow
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            !runtimeReady -> "Install runtime"
                            running -> "Preview"
                            else -> "Start"
                        },
                        modifier = Modifier.padding(start = 6.dp),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
                if (running && workspace.kind != ProjectKind.Static) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier
                            .width(102.dp)
                            .height(48.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LinkoraTheme.colors.brandSoft,
                            contentColor = LinkoraTheme.colors.brand,
                        ),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.brand),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 10.dp,
                            vertical = 6.dp,
                        ),
                    ) {
                        Icon(
                            Icons.Rounded.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text("Stop", modifier = Modifier.padding(start = 4.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanMetricRow(uptime: Long?, memory: Long?, runtime: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SystemTelemetryTile("Uptime", uptime?.let(::formatRuntimeDuration) ?: "--", modifier = Modifier.weight(1f))
        SystemTelemetryTile("Process RAM", memory?.let { "$it MB" } ?: "--", modifier = Modifier.weight(1f))
        SystemTelemetryTile("Runtime", runtime, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CleanLogsPanel(logs: List<String>) {
    val context = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    var follow by rememberSaveable { mutableStateOf(true) }
    var pausedSnapshot by remember { mutableStateOf<List<String>>(emptyList()) }
    var clearedAtCount by rememberSaveable { mutableStateOf(0) }

    val effectiveSource = if (follow) logs else pausedSnapshot
    val safeOffset = if (clearedAtCount > effectiveSource.size) 0 else clearedAtCount
    val visibleLines = effectiveSource.drop(safeOffset).takeLast(150).let { lines ->
        val q = search.trim()
        if (q.isEmpty()) lines else lines.filter { it.contains(q, ignoreCase = true) }
    }
    val outputText = when {
        effectiveSource.isEmpty() -> "No output"
        safeOffset >= effectiveSource.size && search.isBlank() -> "View cleared (stored logs preserved). Tap Restore to show all."
        visibleLines.isEmpty() -> "No lines match \"${search.trim()}\"."
        else -> visibleLines.joinToString("\n")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SystemSectionLabel(
            label = "Console (${visibleLines.size}/${effectiveSource.size})",
            actionLabel = if (visibleLines.isEmpty()) null else "Copy",
            onAction = if (visibleLines.isEmpty()) null else {
                {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Linkora logs", outputText))
                    android.widget.Toast.makeText(context, "Copied logs", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
        )
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search logs", fontSize = 13.sp) },
            shape = RoundedCornerShape(9.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clickable {
                        if (follow) {
                            pausedSnapshot = logs
                            follow = false
                        } else {
                            follow = true
                        }
                    },
                color = if (follow) LinkoraTheme.colors.successSoft else LinkoraTheme.colors.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (follow) LinkoraTheme.colors.success else LinkoraTheme.colors.border),
            ) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (follow) "Following" else "Paused · Resume",
                        color = if (follow) LinkoraTheme.colors.success else LinkoraTheme.colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clickable {
                        clearedAtCount = if (safeOffset > 0) 0 else effectiveSource.size
                    },
                color = LinkoraTheme.colors.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (safeOffset > 0) "Restore view" else "Clear view",
                        color = LinkoraTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = LinkoraTheme.colors.consoleBg,
            contentColor = LinkoraTheme.colors.consoleText,
            shape = RoundedCornerShape(10.dp),
        ) {
            Text(
                text = outputText,
                modifier = Modifier.padding(14.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun CleanPublishPanel(
    hostingAccess: HostingAccess,
    localNetworkUrl: String?,
    authState: AuthUiState,
    connectorState: TunnelConnectorState,
    onSelectHostingAccess: (HostingAccess) -> Unit,
    onUseLinkora: () -> Unit,
    connectorReady: Boolean,
    onConnectOwnDomain: (String, String) -> Unit,
    onInstallConnector: () -> Unit,
    onStopConnector: () -> Unit,
) {
    var publicSelected by rememberSaveable { mutableStateOf(false) }
    var ownDomainSelected by rememberSaveable { mutableStateOf(false) }
    var hostname by rememberSaveable { mutableStateOf("") }
    var tunnelToken by rememberSaveable { mutableStateOf("") }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    val showRemotePublic = connectorReady || connectorState !is TunnelConnectorState.Stopped

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SystemSectionLabel("Exposure")
        CleanPublishChoice(
            icon = Icons.Rounded.Smartphone,
            title = "This phone",
            description = "127.0.0.1 · Local only",
            selected = !publicSelected && hostingAccess == HostingAccess.DeviceOnly,
            onClick = {
                publicSelected = false
                onSelectHostingAccess(HostingAccess.DeviceOnly)
            },
        )
        CleanPublishChoice(
            icon = Icons.Rounded.Wifi,
            title = "Local network",
            description = localNetworkUrl?.removePrefix("http://") ?: "Same Wi-Fi / LAN",
            selected = !publicSelected && hostingAccess == HostingAccess.LocalNetwork,
            onClick = {
                publicSelected = false
                onSelectHostingAccess(HostingAccess.LocalNetwork)
            },
        )
        if (showRemotePublic) {
            CleanPublishChoice(
                icon = Icons.Rounded.Public,
                title = "Public URL",
                description = "Public Connector tunnel",
                selected = publicSelected,
                onClick = { publicSelected = true },
            )
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onInstallConnector),
                color = LinkoraTheme.colors.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Remote public URL", color = LinkoraTheme.colors.textSecondary, fontSize = 12.sp)
                    Text("Get Connector ›", color = LinkoraTheme.colors.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (showRemotePublic && publicSelected) {
            SystemSectionLabel("Hostname")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanProviderChoice(
                    title = "Linkora",
                    description = if (authState is AuthUiState.SignedIn) "Account hostname" else "Sign in",
                    onClick = onUseLinkora,
                    modifier = Modifier.weight(1f),
                )
                CleanProviderChoice(
                    title = "Custom domain",
                    description = "Cloudflare token",
                    onClick = { ownDomainSelected = !ownDomainSelected },
                    modifier = Modifier.weight(1f),
                    selected = ownDomainSelected,
                )
            }
            if (ownDomainSelected) {
                OutlinedTextField(
                    value = hostname,
                    onValueChange = {
                        hostname = it.lowercase().trim()
                        validationError = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    label = { Text("Public hostname") },
                    placeholder = { Text("app.example.com") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = tunnelToken,
                    onValueChange = {
                        tunnelToken = it.trim()
                        validationError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Cloudflare tunnel token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                validationError?.let {
                    Text(it, color = LinkoraTheme.colors.brand, style = MaterialTheme.typography.bodyMedium)
                }
                ActionButton(
                    label = if (connectorReady) "Connect domain" else "Install connector",
                    onClick = {
                        if (!connectorReady) {
                            onInstallConnector()
                        } else {
                            when {
                                !STANDALONE_HOSTNAME_PATTERN.matches(hostname) ->
                                    validationError = "Enter a valid hostname such as app.example.com."
                                tunnelToken.length < 20 ->
                                    validationError = "Enter the tunnel token from Cloudflare."
                                else -> onConnectOwnDomain(hostname, tunnelToken)
                            }
                        }
                    },
                    enabled = connectorState !is TunnelConnectorState.Starting &&
                        connectorState !is TunnelConnectorState.Reconnecting,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (connectorState is TunnelConnectorState.Running) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                color = LinkoraTheme.colors.successSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, LinkoraTheme.colors.success),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Language, contentDescription = null, tint = LinkoraTheme.colors.success)
                    Column(modifier = Modifier.padding(start = 10.dp)) {
                        Text("Public connection online", fontWeight = FontWeight.Bold)
                        Text(connectorState.hostname, color = LinkoraTheme.colors.textSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = onStopConnector) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop public connection", tint = LinkoraTheme.colors.brand)
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanPublishChoice(
    icon: ImageVector,
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            ),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier.padding(13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = LinkoraTheme.colors.brand,
                    unselectedColor = LinkoraTheme.colors.borderStrong,
                ),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            ) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(
                    description,
                    modifier = Modifier.padding(top = 2.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(icon, contentDescription = null, tint = LinkoraTheme.colors.textPrimary)
        }
    }
}

@Composable
private fun CleanProviderChoice(
    title: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    Surface(
        modifier = modifier
            .heightIn(min = 96.dp)
            .clickable(onClick = onClick),
        color = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(
                description,
                modifier = Modifier.padding(top = 6.dp),
                color = LinkoraTheme.colors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun LinkoraHeader(onOpenRuntimes: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_linkora_wordmark),
                contentDescription = "Linkora",
                colorFilter = ColorFilter.tint(LinkoraTheme.colors.textPrimary),
                modifier = Modifier.size(width = 94.dp, height = 28.dp),
            )
            Box(modifier = Modifier.weight(1f))
            ActionButton(
                label = "Runtimes",
                onClick = onOpenRuntimes,
                style = ActionStyle.Neutral,
                compact = true,
            )
        }
    }
}

@Composable
private fun ServiceModeScreen(
    selectedMode: AppMode?,
    onContinue: (AppMode) -> Unit,
) {
    var selection by rememberSaveable(selectedMode) { mutableStateOf(selectedMode) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 24.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            SectionLabel("Connection")
            Text(
                text = "Choose how you want to publish.",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = "You can change this later without changing your project files.",
                modifier = Modifier.padding(top = 8.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        item {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ServiceModeCard(
                    title = "Linkora managed",
                    description = "Sign in to claim a Linkora hostname and use managed publishing.",
                    code = "LINKORA",
                    selected = selection == AppMode.LinkoraManaged,
                    onSelect = { selection = AppMode.LinkoraManaged },
                )
                ServiceModeCard(
                    title = "Standalone",
                    description = "Run locally or connect your own domain without a Linkora account.",
                    code = "OWN DOMAIN",
                    selected = selection == AppMode.Standalone,
                    onSelect = { selection = AppMode.Standalone },
                )
            }
        }

        item {
            ActionButton(
                label = "Continue",
                onClick = { selection?.let(onContinue) },
                enabled = selection != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            )
        }
    }
}

@Composable
private fun ServiceModeCard(
    title: String,
    description: String,
    code: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onSelect,
                role = Role.RadioButton,
            ),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = description,
                    modifier = Modifier.padding(top = 4.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = code,
                    modifier = Modifier.padding(top = 9.dp),
                    color = if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.success,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                )
            }
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = LinkoraTheme.colors.brand,
                    unselectedColor = LinkoraTheme.colors.borderStrong,
                ),
            )
        }
    }
}

@Composable
private fun SetupProgress(currentStep: Int, appMode: AppMode) {
    val steps = if (appMode == AppMode.LinkoraManaged) {
        listOf("Project", "Account", "Run")
    } else {
        listOf("Project", "Run", "Publish")
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            steps.forEachIndexed { index, label ->
                val stepNumber = index + 1
                val current = stepNumber == currentStep
                val complete = stepNumber < currentStep
                Surface(
                    modifier = Modifier.weight(1f),
                    color = if (current) LinkoraTheme.colors.brand else Color.Transparent,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stepNumber.toString(),
                            color = if (current) LinkoraTheme.colors.surface else if (complete) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                        )
                        Text(
                            text = label,
                            modifier = Modifier.padding(start = 6.dp),
                            color = if (current) LinkoraTheme.colors.surface else LinkoraTheme.colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimeManagerScreen(
    packState: RuntimePackUiState,
    downloadState: RuntimeDownloadUiState,
    runningPackIds: Set<String> = emptySet(),
    discoveredProviders: List<top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider>,
    genericRuntimes: List<top.linkora.mobile.platform.GenericRuntimeInstanceState> = emptyList(),
    onOpenGenericRuntime: (String) -> Unit = {},
    genericExtensions: List<top.linkora.mobile.platform.DiscoveredExtensionWithGrant> = emptyList(),
    onApproveExtensionCapabilities: (top.linkora.mobile.platform.DiscoveredGenericExtension, Set<String>) -> Unit = { _, _ -> },
    onRevokeExtensionAccess: (String) -> Unit = {},
    pcControlState: PcControlUiState,
    onBack: () -> Unit,
    onDownload: (String) -> Unit,
    onCancel: (String) -> Unit,
    onInstall: (String) -> Unit,
    onRemoveInstaller: (String) -> Unit,
    onOpenPcControl: () -> Unit,
    onOpenProvider: (top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider) -> Unit,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeExtensionForDialog by remember {
        mutableStateOf<top.linkora.mobile.platform.DiscoveredExtensionWithGrant?>(null)
    }
    val q = searchQuery.trim()
    val runtimes = listOf(
        packState.node to downloadState["node"],
        packState.php to downloadState["php"],
        packState.mariaDb to downloadState["mariadb"],
        packState.sqlite to downloadState["sqlite"],
        packState.valkey to downloadState["valkey"],
        packState.nginx to downloadState["nginx"],
        packState.connector to downloadState["connector"],
    )
    val installedCount = runtimes.count { it.first.state == RuntimePackState.Ready }
    val deviceAbi = runtimes.firstOrNull()?.second?.artifact?.abi ?: "unknown"
    val coreRuntimes = runtimes.take(2).filter { (insp, _) ->
        q.isEmpty() || runtimeTitle(insp.spec.id).contains(q, ignoreCase = true) || insp.spec.id.contains(q, ignoreCase = true)
    }
    val addonRuntimes = runtimes.drop(2).filter { (insp, _) ->
        q.isEmpty() || runtimeTitle(insp.spec.id).contains(q, ignoreCase = true) || insp.spec.id.contains(q, ignoreCase = true)
    }
    val filteredGenericRuntimes = genericRuntimes.filter { inst ->
        val desc = inst.runtime.descriptor
        q.isEmpty() || desc.name.contains(q, ignoreCase = true) || desc.id.contains(q, ignoreCase = true) || inst.runtime.packageName.contains(q, ignoreCase = true)
    }
    val filteredGenericExtensions = genericExtensions.filter { item ->
        val desc = item.extension.descriptor
        q.isEmpty() || desc.name.contains(q, ignoreCase = true) || desc.id.contains(q, ignoreCase = true) || item.extension.packageName.contains(q, ignoreCase = true)
    }
    val v2Runtimes = discoveredProviders.filter {
        it.type == MarketplaceModuleType.Runtime && (
            q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
            )
    }
    val v2Extensions = discoveredProviders.filter {
        it.type == MarketplaceModuleType.Extension && (
            q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
            )
    }
    val filteredModules = packState.modules.filter { mod ->
        q.isEmpty() ||
            (mod.descriptor?.name?.contains(q, ignoreCase = true) == true) ||
            mod.packageName.contains(q, ignoreCase = true)
    }

    activeExtensionForDialog?.let { selected ->
        val latest = genericExtensions.firstOrNull {
            it.extension.packageName == selected.extension.packageName
        } ?: selected
        val requested = latest.extension.descriptor.requires.toSet()
            .ifEmpty { latest.extension.descriptor.optional.toSet() }
        top.linkora.mobile.ui.platform.CapabilityApprovalDialog(
            extension = latest.extension,
            requestedCapabilities = requested,
            alreadyGranted = latest.activeCapabilities,
            onApprove = { caps ->
                onApproveExtensionCapabilities(latest.extension, caps)
                activeExtensionForDialog = null
            },
            onRevoke = {
                onRevokeExtensionAccess(latest.extension.packageName)
                activeExtensionForDialog = null
            },
            onDismiss = { activeExtensionForDialog = null },
        )
    }

    Scaffold(
        containerColor = LinkoraTheme.colors.canvas,
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .height(58.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "Runtime Manager",
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        color = LinkoraTheme.colors.actionSurface,
                        shape = RoundedCornerShape(7.dp),
                    ) {
                        Text(
                            text = deviceAbi,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = LinkoraTheme.colors.textSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SystemTelemetryTile(
                        label = "PACKS",
                        value = "$installedCount/${runtimes.size}",
                        highlight = installedCount == runtimes.size,
                        modifier = Modifier.weight(1f),
                    )
                    SystemTelemetryTile(
                        label = "MODULAR",
                        value = "${genericRuntimes.size + discoveredProviders.count { it.type == MarketplaceModuleType.Runtime }}",
                        modifier = Modifier.weight(1f),
                    )
                    SystemTelemetryTile(
                        label = "EXTENSIONS",
                        value = "${genericExtensions.size + packState.modules.size + discoveredProviders.count { it.type == MarketplaceModuleType.Extension }}",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search runtimes & extensions", fontSize = 13.sp) },
                    shape = RoundedCornerShape(9.dp),
                )
            }

            if (coreRuntimes.isNotEmpty()) {
                item { SystemSectionLabel("Core Runtimes") }
                item {
                    RuntimePackGroup(
                        runtimes = coreRuntimes,
                        runningPackIds = runningPackIds,
                        onDownload = onDownload,
                        onCancel = onCancel,
                        onInstall = onInstall,
                        onRemoveInstaller = onRemoveInstaller,
                    )
                }
            }

            if (addonRuntimes.isNotEmpty()) {
                item { SystemSectionLabel("Add-on Runtimes") }
                item {
                    RuntimePackGroup(
                        runtimes = addonRuntimes,
                        runningPackIds = runningPackIds,
                        onDownload = onDownload,
                        onCancel = onCancel,
                        onInstall = onInstall,
                        onRemoveInstaller = onRemoveInstaller,
                    )
                }
            }

            if (filteredGenericRuntimes.isNotEmpty()) {
                item { SystemSectionLabel("Modular Runtimes (v3)") }
                item {
                    CleanListGroup {
                        filteredGenericRuntimes.forEachIndexed { index, inst ->
                            val desc = inst.runtime.descriptor
                            val statusText = when (inst.status.state) {
                                top.linkora.module.contract.GenericRuntimeState.Running -> "Running"
                                top.linkora.module.contract.GenericRuntimeState.Starting -> "Starting"
                                top.linkora.module.contract.GenericRuntimeState.Preparing -> "Preparing"
                                top.linkora.module.contract.GenericRuntimeState.Failed -> "Failed"
                                else -> "Open"
                            }
                            CleanSettingsRow(
                                icon = Icons.Rounded.Code,
                                title = desc.name,
                                subtitle = "v${desc.version} · ${inst.runtime.trustTier.label} · ${inst.runtime.packageName}",
                                value = statusText,
                                onClick = { onOpenGenericRuntime(desc.id) },
                                last = index == filteredGenericRuntimes.lastIndex,
                            )
                        }
                    }
                }
            }

            if (filteredGenericExtensions.isNotEmpty()) {
                item { SystemSectionLabel("Modular Extensions (v3)") }
                item {
                    CleanListGroup {
                        filteredGenericExtensions.forEachIndexed { index, item ->
                            val ext = item.extension
                            val desc = ext.descriptor
                            val grantedCount = item.activeCapabilities.size
                            val declaredCount = (desc.requires + desc.optional).distinct().size
                            val statusText = if (grantedCount > 0) "Approved ($grantedCount)" else "Approve"
                            CleanSettingsRow(
                                icon = Icons.Rounded.Extension,
                                title = desc.name,
                                subtitle = "v${desc.version} · ${ext.trustTier.label} · $grantedCount/$declaredCount caps · ${ext.packageName}",
                                value = statusText,
                                onClick = { activeExtensionForDialog = item },
                                last = index == filteredGenericExtensions.lastIndex,
                            )
                        }
                    }
                }
            }

            if (v2Runtimes.isNotEmpty()) {
                item { SystemSectionLabel("v2 Runtimes") }
                item {
                    CleanListGroup {
                        v2Runtimes.forEachIndexed { index, provider ->
                            val isQa = provider.packageName.endsWith(".qa")
                            val ver = provider.version.removePrefix("v").ifBlank { "2" }
                            CleanSettingsRow(
                                icon = Icons.Rounded.Code,
                                title = if (isQa) "${provider.name} (QA)" else provider.name,
                                subtitle = "v$ver · ${provider.packageName}",
                                value = if (provider.openAction != null) "Open" else "Ready",
                                onClick = if (provider.openAction != null) {
                                    { onOpenProvider(provider) }
                                } else {
                                    null
                                },
                                last = index == v2Runtimes.lastIndex,
                            )
                        }
                    }
                }
            }

            if (filteredModules.isNotEmpty() || v2Extensions.isNotEmpty()) {
                item { SystemSectionLabel("Extensions") }
                item {
                    CleanListGroup {
                        filteredModules.forEachIndexed { index, module ->
                            val descriptor = module.descriptor
                            val isServerManagement = descriptor?.id == KnownLinkoraModules.SERVER_MANAGEMENT
                            val lastItem = index == filteredModules.lastIndex && v2Extensions.isEmpty()
                            CleanSettingsRow(
                                icon = Icons.Rounded.DevicesOther,
                                title = descriptor?.name ?: module.packageName,
                                subtitle = when {
                                    isServerManagement -> pcControlState.lanAddress?.let {
                                        "$it:${pcControlState.lanPort}"
                                    } ?: pcControlState.statusLabel
                                    descriptor != null ->
                                        "${descriptor.version} · ${module.trust.name}"
                                    else -> module.packageName
                                },
                                value = when {
                                    isServerManagement && module.state == LinkoraModuleState.Ready -> "Open"
                                    module.state == LinkoraModuleState.Ready -> "Ready"
                                    module.state == LinkoraModuleState.Incompatible -> "Update"
                                    else -> "Blocked"
                                },
                                onClick = if (
                                    isServerManagement &&
                                    module.state == LinkoraModuleState.Ready &&
                                    module.trust != LinkoraModuleTrust.Community
                                ) {
                                    onOpenPcControl
                                } else {
                                    null
                                },
                                last = lastItem,
                            )
                        }
                        v2Extensions.forEachIndexed { index, provider ->
                            val isQa = provider.packageName.endsWith(".qa")
                            val ver = provider.version.removePrefix("v").ifBlank { "2" }
                            CleanSettingsRow(
                                icon = Icons.Rounded.Extension,
                                title = if (isQa) "${provider.name} (QA)" else provider.name,
                                subtitle = "v$ver · ${provider.packageName}",
                                value = if (provider.openAction != null) "Open" else "Ready",
                                onClick = if (provider.openAction != null) {
                                    { onOpenProvider(provider) }
                                } else {
                                    null
                                },
                                last = index == v2Extensions.lastIndex,
                            )
                        }
                    }
                }
            }

            if (coreRuntimes.isEmpty() && addonRuntimes.isEmpty() && v2Runtimes.isEmpty() && filteredModules.isEmpty() && v2Extensions.isEmpty()) {
                item {
                    CleanMessagePanel("No runtimes or extensions match \"$q\".")
                }
            }
        }
    }
}

@Composable
private fun PcControlSettingsScreen(
    state: PcControlUiState,
    onBack: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onConfigurePersistence: () -> Unit,
    onOpenPairing: () -> Unit,
    onClosePairing: () -> Unit,
    onRevokePanelSession: (String) -> Unit,
    onRevokeAllPanelSessions: () -> Unit,
    onRotateTls: () -> Unit,
    onSetRequireBrowserPairing: (Boolean) -> Unit,
    onSetUseHttps: (Boolean) -> Unit,
) {
    val canEnable = state.status !in setOf(
        PcControlStatus.NotInstalled,
        PcControlStatus.SignatureMismatch,
    )
    val scheme = if (state.useHttps) "https" else "http"
    var confirmDisablePairing by remember { mutableStateOf(false) }
    var confirmDisableHttps by remember { mutableStateOf(false) }

    if (confirmDisablePairing) {
        AlertDialog(
            onDismissRequest = { confirmDisablePairing = false },
            containerColor = LinkoraTheme.colors.surface,
            titleContentColor = LinkoraTheme.colors.textPrimary,
            textContentColor = LinkoraTheme.colors.textPrimary,
            title = { Text("Disable browser pairing?") },
            text = {
                Text(
                    "Any LAN device will be able to access the dashboard without a one-time code. Active sessions and pairing codes will be revoked.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDisablePairing = false
                        onSetRequireBrowserPairing(false)
                    },
                ) {
                    Text("Disable pairing", color = LinkoraTheme.colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisablePairing = false }) {
                    Text("Keep on", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
    }

    if (confirmDisableHttps) {
        AlertDialog(
            onDismissRequest = { confirmDisableHttps = false },
            containerColor = LinkoraTheme.colors.surface,
            titleContentColor = LinkoraTheme.colors.textPrimary,
            textContentColor = LinkoraTheme.colors.textPrimary,
            title = { Text("Switch to plain HTTP?") },
            text = {
                Text(
                    "Panel traffic will be unencrypted on your LAN. The listener restarts on http:// and revokes active sessions and pairing codes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDisableHttps = false
                        onSetUseHttps(false)
                    },
                ) {
                    Text("Switch to HTTP", color = LinkoraTheme.colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisableHttps = false }) {
                    Text("Keep HTTPS", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
    }

    Scaffold(
        containerColor = LinkoraTheme.colors.canvas,
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .height(58.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        "Server Management",
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    CleanStatusBadge(
                        if (state.transportState == "listening") {
                            if (state.useHttps) "HTTPS" else "HTTP"
                        } else {
                            state.statusLabel
                        },
                        state.transportState == "listening",
                    )
                }
            }
        },
    ) { scaffoldPadding ->
        val pcContext = LocalContext.current
        var securityDetailsExpanded by rememberSaveable { mutableStateOf(false) }
        val dashboardUrl = state.lanAddress?.let { "$scheme://$it:${state.lanPort}" }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CleanListGroup {
                    CleanServiceToggleRow(
                        icon = Icons.Rounded.DevicesOther,
                        title = "LAN Dashboard",
                        subtitle = dashboardUrl
                            ?: if (state.enabled) state.transportReason.ifBlank { state.transportState } else "Disabled",
                        checked = state.enabled,
                        onCheckedChange = onSetEnabled,
                        onClick = { if (canEnable) onSetEnabled(!state.enabled) },
                        last = dashboardUrl == null,
                    )
                    if (dashboardUrl != null) {
                        CleanActionRow(
                            icon = Icons.Rounded.ContentCopy,
                            title = "Copy panel address",
                            subtitle = dashboardUrl,
                            value = "Copy",
                            onClick = {
                                val clipboard = pcContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as? android.content.ClipboardManager
                                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Linkora Panel URL", dashboardUrl))
                                android.widget.Toast.makeText(pcContext, "Copied $dashboardUrl", android.widget.Toast.LENGTH_SHORT).show()
                            },
                            last = true,
                        )
                    }
                }
            }

            if (canEnable) {
                item { SystemSectionLabel("Security") }
                item {
                    CleanListGroup {
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.Info,
                            title = "Require browser pairing",
                            subtitle = if (state.requireBrowserPairing) "One-time code required" else "Open on LAN",
                            checked = state.requireBrowserPairing,
                            onCheckedChange = { wantPairing ->
                                if (wantPairing) onSetRequireBrowserPairing(true) else confirmDisablePairing = true
                            },
                            onClick = {
                                if (!state.requireBrowserPairing) onSetRequireBrowserPairing(true) else confirmDisablePairing = true
                            },
                            last = false,
                        )
                        CleanServiceToggleRow(
                            icon = Icons.Rounded.Wifi,
                            title = "Use HTTPS",
                            subtitle = if (state.useHttps) "TLS 1.2/1.3 · SHA-256 verified" else "Unencrypted HTTP",
                            checked = state.useHttps,
                            onCheckedChange = { wantHttps ->
                                if (wantHttps) onSetUseHttps(true) else confirmDisableHttps = true
                            },
                            onClick = {
                                if (!state.useHttps) onSetUseHttps(true) else confirmDisableHttps = true
                            },
                            last = !(state.enabled && state.useHttps && state.tlsFingerprint != null),
                        )
                        val fingerprint = if (state.enabled && state.useHttps) state.tlsFingerprint else null
                        if (fingerprint != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "TLS SHA-256",
                                    color = LinkoraTheme.colors.textSecondary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp,
                                )
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = LinkoraTheme.colors.canvas,
                                    shape = RoundedCornerShape(7.dp),
                                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                                ) {
                                    Text(
                                        text = fingerprint,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        color = LinkoraTheme.colors.textPrimary,
                                        modifier = Modifier.padding(9.dp),
                                    )
                                }
                                ActionButton(
                                    label = "Rotate TLS certificate",
                                    onClick = onRotateTls,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = ActionStyle.Neutral,
                                    compact = true,
                                )
                            }
                        }
                    }
                }
                if (state.securityWarnings.isNotEmpty()) {
                    item {
                        val summaryParts = buildList {
                            if (!state.useHttps) add("Unencrypted HTTP")
                            if (!state.requireBrowserPairing) add("Open on LAN without pairing")
                        }.ifEmpty { listOf("${state.securityWarnings.size} active notice(s)") }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { securityDetailsExpanded = !securityDetailsExpanded },
                            color = LinkoraTheme.colors.brandSoft,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, LinkoraTheme.colors.brand.copy(alpha = 0.35f)),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Reduced LAN protection",
                                        color = LinkoraTheme.colors.brand,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = if (securityDetailsExpanded) "Hide details" else "Details",
                                        color = LinkoraTheme.colors.brand,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    text = summaryParts.joinToString(" · "),
                                    color = LinkoraTheme.colors.textPrimary,
                                    fontSize = 11.5.sp,
                                )
                                if (securityDetailsExpanded) {
                                    state.securityWarnings.forEach { warning ->
                                        Text(
                                            text = "• $warning",
                                            color = LinkoraTheme.colors.textPrimary,
                                            fontSize = 11.5.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.enabled && canEnable) {
                item {
                    SystemSectionLabel(
                        label = "Browser Pairing",
                        actionLabel = if (state.panelSessions.isNotEmpty()) "${state.panelSessions.size} active" else null,
                    )
                }
                item {
                    CleanListGroup {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (!state.requireBrowserPairing) {
                                Text(
                                    text = "Pairing disabled · LAN devices connect directly without a code.",
                                    color = LinkoraTheme.colors.brand,
                                    fontSize = 12.sp,
                                )
                            } else {
                                val activeCode = state.pairingCode
                                if (activeCode != null) {
                                    val formatted = if (activeCode.length == 8) {
                                        "${activeCode.substring(0, 4)}-${activeCode.substring(4)}"
                                    } else {
                                        activeCode
                                    }
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = LinkoraTheme.colors.canvas,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, LinkoraTheme.colors.brand),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = "ONE-TIME CODE",
                                                    color = LinkoraTheme.colors.brand,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 0.6.sp,
                                                )
                                                Text(
                                                    text = formatted,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 22.sp,
                                                    color = LinkoraTheme.colors.textPrimary,
                                                )
                                                Text(
                                                    text = "${state.pairingAttemptsLeft} attempts left · single-use",
                                                    color = LinkoraTheme.colors.textSecondary,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            TextButton(onClick = onClosePairing) {
                                                Text("Close", color = LinkoraTheme.colors.brand, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                } else {
                                    ActionButton(
                                        label = "Generate pairing code",
                                        onClick = onOpenPairing,
                                        modifier = Modifier.fillMaxWidth(),
                                        style = ActionStyle.Primary,
                                        compact = true,
                                    )
                                }

                                HorizontalDivider(color = LinkoraTheme.colors.border)
                                if (state.panelSessions.isEmpty()) {
                                    Text(
                                        text = "No paired browser sessions",
                                        color = LinkoraTheme.colors.textSecondary,
                                        fontSize = 12.sp,
                                    )
                                } else {
                                    state.panelSessions.forEach { session ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = session.clientName,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = LinkoraTheme.colors.textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "${session.sessionId.take(8)} · ${session.transportScheme.uppercase()} · ${formatPcControlClock(session.lastSeenAtEpochMs)}",
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = LinkoraTheme.colors.textSecondary,
                                                )
                                            }
                                            TextButton(onClick = { onRevokePanelSession(session.sessionId) }) {
                                                Text("Revoke", color = LinkoraTheme.colors.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    ActionButton(
                                        label = "Revoke all sessions",
                                        onClick = onRevokeAllPanelSessions,
                                        modifier = Modifier.fillMaxWidth(),
                                        style = ActionStyle.Destructive,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { SystemSectionLabel("Status") }
            item {
                CleanListGroup {
                    CleanSettingsRow(
                        icon = Icons.Rounded.DevicesOther,
                        title = "Extension",
                        subtitle = state.installedVersion ?: "Not installed",
                        value = state.statusLabel,
                        onClick = null,
                    )
                    CleanSettingsRow(
                        icon = Icons.Rounded.Info,
                        title = "Broker session",
                        subtitle = if (state.sessionExpiresAtEpochMs != null) "Local Binder auth" else "Inactive",
                        value = if (state.sessionExpiresAtEpochMs != null) "Active" else "None",
                        onClick = null,
                        last = !(state.enabled && canEnable),
                    )
                    if (state.enabled && canEnable) {
                        CleanSettingsRow(
                            icon = Icons.Rounded.Notifications,
                            title = "Notifications",
                            subtitle = "Foreground keep-alive",
                            value = if (
                                state.mainNotificationsAllowed && state.extensionNotificationsAllowed
                            ) "Allowed" else "Fix",
                            onClick = if (!state.persistenceReady) onConfigurePersistence else null,
                        )
                        CleanSettingsRow(
                            icon = Icons.Rounded.Settings,
                            title = "Battery",
                            subtitle = "Background execution",
                            value = if (state.mainBatteryExempt && state.extensionBatteryExempt) {
                                "Unrestricted"
                            } else {
                                "Fix"
                            },
                            onClick = onConfigurePersistence,
                            last = true,
                        )
                    }
                }
            }
            if (state.enabled && canEnable && !state.persistenceReady) {
                item {
                    ActionButton(
                        label = "Allow background execution",
                        onClick = onConfigurePersistence,
                        modifier = Modifier.fillMaxWidth(),
                        style = ActionStyle.Primary,
                        compact = true,
                    )
                }
            }

            item { SystemSectionLabel("Event Log") }
            item {
                CleanListGroup {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        if (state.auditEvents.isEmpty()) {
                            Text("No events recorded", color = LinkoraTheme.colors.textSecondary, fontSize = 12.sp)
                        } else {
                            state.auditEvents.take(8).forEachIndexed { index, event ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (index == 0) 0.dp else 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = buildString {
                                            append(event.type)
                                            append(" · ")
                                            append(event.outcome)
                                            if (event.subject.isNotBlank()) {
                                                append(" · ")
                                                append(event.subject)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        color = LinkoraTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatPcControlClock(event.atEpochMs),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = LinkoraTheme.colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.enabled) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionButton(
                            label = "Reconnect",
                            onClick = onReconnect,
                            modifier = Modifier.weight(1f),
                            style = ActionStyle.Neutral,
                            compact = true,
                        )
                        ActionButton(
                            label = "Disable",
                            onClick = { onSetEnabled(false) },
                            modifier = Modifier.weight(1f),
                            style = ActionStyle.Destructive,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimePackGroup(
    runtimes: List<Pair<RuntimePackInspection, RuntimeDownloadState>>,
    runningPackIds: Set<String> = emptySet(),
    onDownload: (String) -> Unit,
    onCancel: (String) -> Unit,
    onInstall: (String) -> Unit,
    onRemoveInstaller: (String) -> Unit,
) {
    CleanListGroup {
        runtimes.forEachIndexed { index, (inspection, download) ->
            RuntimePackRow(
                inspection = inspection,
                download = download,
                isRunning = inspection.spec.id in runningPackIds,
                onDownload = { onDownload(inspection.spec.id) },
                onCancel = { onCancel(inspection.spec.id) },
                onInstall = { onInstall(inspection.spec.id) },
                onRemoveInstaller = { onRemoveInstaller(inspection.spec.id) },
                last = index == runtimes.lastIndex,
            )
        }
    }
}

@Composable
private fun RuntimePackRow(
    inspection: RuntimePackInspection,
    download: RuntimeDownloadState,
    isRunning: Boolean = false,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onRemoveInstaller: () -> Unit,
    last: Boolean,
) {
    val installed = inspection.state == RuntimePackState.Ready
    val failed = inspection.state in setOf(
        RuntimePackState.Invalid,
        RuntimePackState.Incompatible,
    ) || download.phase == RuntimeDownloadPhase.Failed
    val showDownloadDetails = !installed || download.phase in setOf(
        RuntimeDownloadPhase.Downloading,
        RuntimeDownloadPhase.ReadyToInstall,
        RuntimeDownloadPhase.Installing,
        RuntimeDownloadPhase.Failed,
    )

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CleanRowIcon(runtimeIcon(inspection.spec.id))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = runtimeTitle(inspection.spec.id),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${inspection.spec.runtimeVersion} · ${download.artifact.abi}",
                        modifier = Modifier.padding(top = 2.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                RuntimeStatusBadge(
                    label = if (installed && isRunning) "Running" else runtimeDownloadLabel(inspection, download),
                    error = failed,
                    active = installed,
                )
            }
        }

        if (showDownloadDetails) {
            Column(
                modifier = Modifier.padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = 11.dp,
                ),
            ) {
                if (download.phase == RuntimeDownloadPhase.Downloading) {
                    val progress = download.progress
                    if (progress == null) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.brand,
                            trackColor = LinkoraTheme.colors.border,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.brand,
                            trackColor = LinkoraTheme.colors.border,
                        )
                    }
                }

                if (failed || download.phase != RuntimeDownloadPhase.Idle) {
                    Text(
                        text = runtimeDownloadMessage(inspection, download),
                        modifier = Modifier.padding(top = if (download.phase == RuntimeDownloadPhase.Downloading) 7.dp else 0.dp),
                        color = if (failed) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }

                when {
                    download.phase == RuntimeDownloadPhase.Unavailable -> ActionButton(
                        label = "Not available for this device",
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        compact = true,
                    )
                    download.phase == RuntimeDownloadPhase.Downloading -> ActionButton(
                        label = "Cancel download",
                        onClick = onCancel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        style = ActionStyle.Neutral,
                        compact = true,
                    )
                    download.phase == RuntimeDownloadPhase.ReadyToInstall && !installed -> {
                        Row(
                            modifier = Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ActionButton(
                                label = "Install",
                                onClick = onInstall,
                                modifier = Modifier.weight(1f),
                                compact = true,
                            )
                            ActionButton(
                                label = "Delete",
                                onClick = onRemoveInstaller,
                                modifier = Modifier.weight(1f),
                                style = ActionStyle.Neutral,
                                compact = true,
                            )
                        }
                    }
                    download.phase == RuntimeDownloadPhase.ReadyToInstall -> ActionButton(
                        label = "Delete saved installer",
                        onClick = onRemoveInstaller,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        style = ActionStyle.Neutral,
                        compact = true,
                    )
                    download.phase == RuntimeDownloadPhase.Installing -> ActionButton(
                        label = "Waiting for Android",
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        compact = true,
                    )
                    !installed -> ActionButton(
                        label = if (failed) {
                            "Download again"
                        } else {
                            "Download ${formatDownloadSize(download.totalBytes)}"
                        },
                        onClick = onDownload,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        compact = true,
                    )
                }
            }
        }

        if (!last) HorizontalDivider(color = LinkoraTheme.colors.border)
    }
}

private fun runtimeTitle(runtimeId: String): String = when (runtimeId) {
    "node" -> "Node.js"
    "php" -> "PHP"
    "mariadb" -> "MariaDB"
    "sqlite" -> "SQLite"
    "valkey" -> "Valkey"
    "nginx" -> "Nginx"
    "connector" -> "Public connector"
    else -> "Runtime"
}

private fun runtimeIcon(runtimeId: String): ImageVector = when (runtimeId) {
    "node" -> Icons.Rounded.Code
    "php" -> Icons.Rounded.Terminal
    "mariadb" -> Icons.Rounded.Storage
    "sqlite" -> Icons.Rounded.Storage
    "valkey" -> Icons.Rounded.Storage
    "nginx" -> Icons.Rounded.Public
    "connector" -> Icons.Rounded.Cloud
    else -> Icons.Rounded.Code
}

private fun runtimePurpose(runtimeId: String): String = when (runtimeId) {
    "node" -> "JavaScript servers and npm"
    "php" -> "PHP websites and APIs"
    "mariadb" -> "MySQL-compatible database"
    "sqlite" -> "Project-local SQLite databases"
    "valkey" -> "Redis-compatible in-memory cache"
    "nginx" -> "Reverse proxy and static HTTP server"
    "connector" -> "Public domain connection"
    else -> "Optional project runtime"
}

private fun runtimeDownloadLabel(
    inspection: RuntimePackInspection,
    download: RuntimeDownloadState,
): String = when {
    inspection.state == RuntimePackState.Ready -> "Ready"
    download.phase == RuntimeDownloadPhase.Downloading -> download.progress
        ?.let { "${(it * 100).toInt()}%" }
        ?: "Downloading"
    download.phase == RuntimeDownloadPhase.ReadyToInstall -> "Downloaded"
    download.phase == RuntimeDownloadPhase.Installing -> "Installing"
    download.phase == RuntimeDownloadPhase.Failed -> "Failed"
    inspection.state == RuntimePackState.Invalid -> "Repair"
    inspection.state == RuntimePackState.Incompatible ||
        download.phase == RuntimeDownloadPhase.Unavailable -> "Unavailable"
    inspection.state == RuntimePackState.Checking -> "Checking"
    else -> "Not installed"
}

private fun runtimeDownloadMessage(
    inspection: RuntimePackInspection,
    download: RuntimeDownloadState,
): String = when {
    inspection.state == RuntimePackState.Ready &&
        download.phase == RuntimeDownloadPhase.ReadyToInstall ->
        "Runtime installed. The saved installer can be deleted."
    download.phase == RuntimeDownloadPhase.Downloading -> download.message
    download.phase == RuntimeDownloadPhase.ReadyToInstall -> "Download complete. Android will ask you to approve installation."
    download.phase == RuntimeDownloadPhase.Installing -> download.message
    download.phase == RuntimeDownloadPhase.Failed -> download.message
    inspection.state == RuntimePackState.Invalid -> inspection.message
    inspection.state == RuntimePackState.Incompatible -> inspection.message
    download.phase == RuntimeDownloadPhase.Unavailable -> download.message
    else -> "Install this pack when a project needs ${runtimeTitle(inspection.spec.id)}."
}

private fun projectNeedsRuntime(
    projectId: String?,
    runtimePackState: RuntimePackUiState,
): Boolean = when (projectId) {
    "node" -> runtimePackState.node.state != RuntimePackState.Ready
    "php" -> runtimePackState.php.state != RuntimePackState.Ready
    else -> false
}

private fun formatPcControlClock(epochMs: Long?): String {
    if (epochMs == null || epochMs <= 0L) return "unknown"
    val formatter = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return formatter.format(java.util.Date(epochMs))
}

private fun formatDownloadSize(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.0f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.0f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}

@Composable
private fun ProjectTypeScreen(
    appMode: AppMode,
    selectedProjectId: String?,
    runtimePackState: RuntimePackUiState,
    onSelectProject: (ProjectTemplate) -> Unit,
    onContinue: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 20.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            SetupProgress(currentStep = 1, appMode = appMode)
        }

        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                SectionLabel("Choose project")
                Text(
                    text = "What do you want to run?",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    text = "Choose the option that matches the files you want to run on this phone.",
                    modifier = Modifier.padding(top = 8.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        item {
            ProjectTemplateGrid(
                selectedProjectId = selectedProjectId,
                runtimePackState = runtimePackState,
                onSelectProject = onSelectProject,
            )
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                ActionButton(
                    label = if (projectNeedsRuntime(selectedProjectId, runtimePackState)) {
                        "Open Runtime Manager"
                    } else {
                        "Continue with ${projectTemplates.firstOrNull { it.id == selectedProjectId }?.name ?: "project"}"
                    },
                    onClick = onContinue,
                    enabled = selectedProjectId != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = if (selectedProjectId == "php") {
                        "PHP uses the separately installed Linkora PHP Runtime Pack."
                    } else {
                        "You can select your existing project folder after setup."
                    },
                    modifier = Modifier.padding(top = 12.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun ProjectTemplateGrid(
    selectedProjectId: String?,
    runtimePackState: RuntimePackUiState,
    onSelectProject: (ProjectTemplate) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 680.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                projectTemplates.filter { it.available }.chunked(2).forEach { columnProjects ->
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        columnProjects.forEach { project ->
                            ProjectTemplateCard(
                                project = project,
                                selected = selectedProjectId == project.id,
                                runtimePackState = runtimePackState,
                                onSelect = { onSelectProject(project) },
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                projectTemplates.filter { it.available }.forEach { project ->
                    ProjectTemplateCard(
                        project = project,
                        selected = selectedProjectId == project.id,
                        runtimePackState = runtimePackState,
                        onSelect = { onSelectProject(project) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectTemplateCard(
    project: ProjectTemplate,
    selected: Boolean,
    runtimePackState: RuntimePackUiState,
    onSelect: () -> Unit,
) {
    val selectable = project.available
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = { if (selectable) onSelect() },
                enabled = selectable,
                role = Role.RadioButton,
            ),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) LinkoraTheme.colors.brandSoft else LinkoraTheme.colors.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
                color = LinkoraTheme.colors.canvas,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = project.code,
                        color = if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(project.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = project.description,
                    modifier = Modifier.padding(top = 3.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = when {
                        project.id == "php" &&
                            runtimePackState.php.state == RuntimePackState.Ready ->
                            "PHP 8.4 READY"
                        project.id == "php" &&
                            runtimePackState.php.state == RuntimePackState.Checking ->
                            "CHECKING PHP RUNTIME"
                        project.id == "php" -> "PHP RUNTIME REQUIRED"
                        project.id == "node" &&
                            runtimePackState.node.state == RuntimePackState.Ready ->
                            "NODE.JS READY"
                        project.id == "node" &&
                            runtimePackState.node.state == RuntimePackState.Checking ->
                            "CHECKING NODE.JS RUNTIME"
                        project.id == "node" -> "NODE.JS RUNTIME REQUIRED"
                        project.runtimePackage != null -> "RUNTIME REQUIRED"
                        else -> "NO RUNTIME NEEDED"
                    },
                    modifier = Modifier.padding(top = 8.dp),
                    color = if (selectable) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            RadioButton(
                selected = selected,
                enabled = selectable,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = LinkoraTheme.colors.brand,
                    unselectedColor = LinkoraTheme.colors.borderStrong,
                ),
            )
        }
    }
}

@Composable
private fun WebSignInScreen(
    selectedProject: ProjectTemplate,
    runtimePackState: RuntimePackUiState,
    authState: AuthUiState,
    projectState: ProjectWorkspaceState,
    onStartSignIn: () -> Unit,
    onReopenBrowser: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRetryProject: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onChangeProject: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 20.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            SetupProgress(currentStep = 2, appMode = AppMode.LinkoraManaged)
        }

        item {
            SectionLabel("Connect account")
            Text(
                text = "Sign in to Linkora.",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = "Your browser handles the password. After approval, it returns you to this app automatically.",
                modifier = Modifier.padding(top = 8.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionLabel("Project to open")
                    Text(
                        text = selectedProject.name,
                        modifier = Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = selectedProject.description,
                        modifier = Modifier.padding(top = 8.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = LinkoraTheme.colors.border,
                    )
                    SummaryRow(
                        label = "Runtime",
                        value = selectedProject.runtimePackage ?: "Built in",
                    )
                    SummaryRow(
                        label = "Install status",
                        value = if (selectedProject.id == "node") {
                            when (runtimePackState.node.state) {
                                RuntimePackState.Ready -> "Verified runtime pack"
                                RuntimePackState.Invalid -> "Runtime pack rejected"
                                RuntimePackState.Incompatible -> "Runtime pack incompatible"
                                RuntimePackState.Missing -> "Node.js Runtime Pack required"
                                RuntimePackState.Checking -> "Checking runtime pack"
                            }
                        } else if (selectedProject.id == "php") {
                            when (runtimePackState.php.state) {
                                RuntimePackState.Ready -> "Verified PHP Runtime Pack"
                                RuntimePackState.Invalid -> "Runtime pack rejected"
                                RuntimePackState.Incompatible -> "Runtime pack incompatible"
                                RuntimePackState.Missing -> "PHP Runtime Pack required"
                                RuntimePackState.Checking -> "Checking runtime pack"
                            }
                        } else {
                            "Ready"
                        },
                    )
                }
            }
        }

        item {
            AuthenticationStatusCard(
                authState = authState,
                onReopenBrowser = onReopenBrowser,
            )
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                ActionButton(
                    label = when (authState) {
                        AuthUiState.Restoring -> "Checking saved session..."
                        AuthUiState.Starting -> "Preparing secure sign-in..."
                        is AuthUiState.AwaitingApproval -> "Open approval page"
                        is AuthUiState.SignedIn -> when (projectState) {
                            ProjectWorkspaceState.Preparing -> "Preparing sample project..."
                            is ProjectWorkspaceState.Error -> "Retry project setup"
                            is ProjectWorkspaceState.Ready -> "Open local project"
                        }
                        else -> "Sign in with browser"
                    },
                    onClick = when {
                        authState is AuthUiState.SignedIn &&
                            projectState is ProjectWorkspaceState.Ready -> onOpenWorkspace
                        authState is AuthUiState.SignedIn &&
                            projectState is ProjectWorkspaceState.Error -> onRetryProject
                        authState is AuthUiState.AwaitingApproval -> onReopenBrowser
                        else -> onStartSignIn
                    },
                    enabled = authState !is AuthUiState.Starting &&
                        authState !is AuthUiState.Restoring &&
                        !(authState is AuthUiState.SignedIn &&
                            projectState is ProjectWorkspaceState.Preparing),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (authState is AuthUiState.AwaitingApproval) {
                    ActionButton(
                        label = "Cancel sign-in",
                        onClick = onCancelSignIn,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        style = ActionStyle.Destructive,
                    )
                }
                if (authState is AuthUiState.SignedIn) {
                    ActionButton(
                        label = "Sign out",
                        onClick = onSignOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        style = ActionStyle.Destructive,
                    )
                }
                ActionButton(
                    label = "Choose a different project",
                    onClick = onChangeProject,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    style = ActionStyle.Neutral,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceScreen(
    appMode: AppMode,
    workspace: ProjectWorkspace,
    notice: String?,
    accountEmail: String?,
    nodeRuntimeState: NodeRuntimeState,
    phpRuntimeState: PhpRuntimeState,
    mariaDbRuntimeState: MariaDbRuntimeState,
    mariaDbPackState: RuntimePackState,
    onPreview: () -> Unit,
    onOpenFiles: () -> Unit,
    onUpdateLaunchCommand: (String) -> Unit,
    onAssignUrl: () -> Unit,
    onChangeProject: () -> Unit,
    onChangeMode: () -> Unit,
    onSignOut: () -> Unit,
    onStartNode: () -> Unit,
    onRestartNode: () -> Unit,
    onStopNode: () -> Unit,
    onInstallNodeDependencies: () -> Unit,
    onStartPhp: () -> Unit,
    onRestartPhp: () -> Unit,
    onStopPhp: () -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onOpenDatabaseExplorer: () -> Unit,
    onManageRuntimes: () -> Unit,
) {
    var showNativeModuleWarning by rememberSaveable { mutableStateOf(false) }
    var showTechnicalDetails by rememberSaveable { mutableStateOf(false) }
    val originReady = when (workspace.kind) {
        ProjectKind.Static -> true
        ProjectKind.Node -> nodeRuntimeState.isRunning
        ProjectKind.Php -> phpRuntimeState.isRunning
    }

    if (showNativeModuleWarning) {
        AlertDialog(
            onDismissRequest = { showNativeModuleWarning = false },
            title = { Text("Some packages may not support Android") },
            text = {
                Text(
                    if (workspace.sqliteCompatibilityDrivers.isNotEmpty()) {
                        "Linkora detected ${workspace.sqliteCompatibilityDrivers.joinToString()}. " +
                            "Their native Android binaries will be replaced inside the private " +
                            "runtime copy with Linkora adapters backed by Node.js SQLite. Common " +
                            "queries, prepared statements, and transactions are supported; advanced " +
                            "native APIs may not be. Your selected project files will not be changed."
                    } else {
                        "Linkora's Android Node.js runtime is experimental. Pure JavaScript packages " +
                            "are supported first. Native packages such as sharp and native bcrypt may " +
                            "fail to install. npm packages and install scripts run with Linkora's app " +
                            "permissions, so continue only for projects you trust. The complete npm " +
                            "log will be shown."
                    },
                )
            },
            confirmButton = {
                ActionButton(
                    label = "Try anyway",
                    onClick = {
                        showNativeModuleWarning = false
                        onInstallNodeDependencies()
                    },
                    compact = true,
                )
            },
            dismissButton = {
                ActionButton(
                    label = "Cancel",
                    onClick = { showNativeModuleWarning = false },
                    style = ActionStyle.Neutral,
                    compact = true,
                )
            },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val sidePadding = ((maxWidth - 680.dp) / 2).coerceAtLeast(20.dp)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = sidePadding,
                top = 20.dp,
                end = sidePadding,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        item {
            SectionLabel("Project workspace")
            Text(
                text = workspace.name,
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = when {
                    workspace.kind == ProjectKind.Static ->
                        "Your website is ready. Open the preview or choose another folder."
                    originReady ->
                        if (appMode == AppMode.LinkoraManaged) {
                            "It is running on this phone. Preview it or assign a public Linkora URL."
                        } else {
                            "It is running on this phone. Preview it or publish with your own setup."
                        }
                    else ->
                        "Start the project, then open its preview."
                },
                modifier = Modifier.padding(top = 6.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        if (notice != null) {
            item {
                StatusPanel("PROJECT NOT CHANGED", notice, error = true)
            }
        }

        item {
            when (workspace.kind) {
                ProjectKind.Static -> StaticServerPanel(
                    workspace = workspace,
                    onPreview = onPreview,
                    onChooseProject = onOpenFiles,
                )
                ProjectKind.Node -> NodeRuntimePanel(
                    workspace = workspace,
                    state = nodeRuntimeState,
                    onPreview = onPreview,
                    onChooseProject = onOpenFiles,
                    onStart = onStartNode,
                    onRestart = onRestartNode,
                    onStop = onStopNode,
                    onInstallDependencies = { showNativeModuleWarning = true },
                    onUpdateLaunchCommand = onUpdateLaunchCommand,
                )
                ProjectKind.Php -> PhpRuntimePanel(
                    workspace = workspace,
                    state = phpRuntimeState,
                    onPreview = onPreview,
                    onChooseProject = onOpenFiles,
                    onStart = onStartPhp,
                    onRestart = onRestartPhp,
                    onStop = onStopPhp,
                    onUpdateLaunchCommand = onUpdateLaunchCommand,
                )
            }
        }

        if (workspace.kind != ProjectKind.Static) {
            item {
                MariaDbPanel(
                    state = mariaDbRuntimeState,
                    packState = mariaDbPackState,
                    onStart = onStartMariaDb,
                    onRestart = onRestartMariaDb,
                    onStop = onStopMariaDb,
                    onExploreDatabase = onOpenDatabaseExplorer,
                    onManageRuntimes = onManageRuntimes,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Project files and settings",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = workspace.visibleLocation,
                        modifier = Modifier.padding(top = 2.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ActionButton(
                    label = if (showTechnicalDetails) "Hide" else "Details",
                    onClick = { showTechnicalDetails = !showTechnicalDetails },
                    modifier = Modifier.padding(start = 12.dp),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
            }
        }

        if (showTechnicalDetails) item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            SectionLabel("Project details")
                            Text(
                                text = workspace.name,
                                modifier = Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        }
                        Surface(
                            color = LinkoraTheme.colors.actionSurface,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, LinkoraTheme.colors.success),
                        ) {
                            Text(
                                text = when (workspace.kind) {
                                    ProjectKind.Static -> "READY"
                                    ProjectKind.Node -> nodeRuntimeState.phase.name.uppercase()
                                    ProjectKind.Php -> phpRuntimeState.phase.name.uppercase()
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                color = LinkoraTheme.colors.success,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = LinkoraTheme.colors.border,
                    )
                    Text(
                        text = "SAVED TO",
                        color = LinkoraTheme.colors.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = workspace.visibleLocation,
                        modifier = Modifier.padding(top = 7.dp),
                        color = LinkoraTheme.colors.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SummaryRow(label = "Local server", value = workspace.localUrl)
                    if (workspace.kind == ProjectKind.Node) {
                        SummaryRow(label = "Runtime", value = "Node.js 24.22.1")
                        SummaryRow(label = "Entry", value = workspace.entryPoint ?: "Not detected")
                        if (workspace.sqliteCompatibilityDrivers.isNotEmpty()) {
                            SummaryRow(
                                label = "SQLite adapter",
                                value = workspace.sqliteCompatibilityDrivers.joinToString(),
                            )
                        }
                    }
                    if (workspace.kind == ProjectKind.Php) {
                        SummaryRow(label = "Runtime", value = "PHP 8.4.27")
                        SummaryRow(label = "Entry", value = workspace.entryPoint ?: "index.php")
                        SummaryRow(label = "Database", value = "SQLite or MariaDB 13")
                    }
                }
            }
        }

        if (showTechnicalDetails && workspace.sqliteCompatibilityDrivers.isNotEmpty()) {
            item {
                StatusPanel(
                    label = "SQLITE COMPATIBILITY",
                    message = "${workspace.sqliteCompatibilityDrivers.joinToString()} will use " +
                        "Linkora's node:sqlite compatibility layer. Runtime-created database files " +
                        "are preserved between restarts.",
                )
            }
        }

        if (showTechnicalDetails) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Project files")
                workspace.files.forEach { fileName ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = fileName.substringAfterLast('.', "FILE").uppercase(),
                                color = LinkoraTheme.colors.brand,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                            )
                            Text(
                                text = fileName,
                                modifier = Modifier.padding(start = 14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SectionLabel("Publish online")
                if (originReady) {
                    ActionButton(
                        label = if (appMode == AppMode.LinkoraManaged) {
                            "Assign Linkora URL"
                        } else {
                            "Publish or share"
                        },
                        onClick = onAssignUrl,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (appMode == AppMode.LinkoraManaged) {
                            "Route a Linkora hostname to the project running on this phone."
                        } else {
                            "Use local access or connect a domain you manage."
                        },
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text = "Start this project to make publishing available.",
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                HorizontalDivider(color = LinkoraTheme.colors.border)
                SectionLabel(if (appMode == AppMode.LinkoraManaged) "Account" else "Service mode")
                Text(
                    text = if (appMode == AppMode.LinkoraManaged) {
                        "Connected as ${accountEmail ?: "Linkora account"}"
                    } else {
                        "Standalone. Linkora sign-in is not required."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                ActionButton(
                    label = "Choose a different project",
                    onClick = onChangeProject,
                    modifier = Modifier.fillMaxWidth(),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
                ActionButton(
                    label = "Change service mode",
                    onClick = onChangeMode,
                    modifier = Modifier.fillMaxWidth(),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
                if (appMode == AppMode.LinkoraManaged) {
                    ActionButton(
                        label = "Sign out",
                        onClick = onSignOut,
                        modifier = Modifier.fillMaxWidth(),
                        style = ActionStyle.Destructive,
                        compact = true,
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun RuntimeStatusBadge(
    label: String,
    error: Boolean = false,
    active: Boolean = true,
) {
    Surface(
        color = when {
            error -> LinkoraTheme.colors.brandSoft
            active -> LinkoraTheme.colors.actionSurface
            else -> LinkoraTheme.colors.actionSurface
        },
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(
            1.dp,
            when {
                error -> LinkoraTheme.colors.brand
                active -> LinkoraTheme.colors.success
                else -> LinkoraTheme.colors.border
            },
        ),
    ) {
        Text(
            text = label.lowercase().replaceFirstChar { it.uppercase() },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            color = when {
                error -> LinkoraTheme.colors.brand
                active -> LinkoraTheme.colors.success
                else -> LinkoraTheme.colors.textSecondary
            },
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun StartCommandEditor(
    workspace: ProjectWorkspace,
    enabled: Boolean,
    onSave: (String) -> Unit,
) {
    var editing by rememberSaveable(workspace.visibleLocation) { mutableStateOf(false) }
    var value by rememberSaveable(workspace.visibleLocation, workspace.launchCommand) {
        mutableStateOf(workspace.launchCommand.orEmpty())
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        color = LinkoraTheme.colors.canvas,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "START COMMAND",
                        color = LinkoraTheme.colors.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = workspace.launchCommand ?: "Not configured",
                        modifier = Modifier.padding(top = 5.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                ActionButton(
                    label = if (editing) "Cancel" else "Change",
                    onClick = { editing = !editing },
                    enabled = enabled,
                    modifier = Modifier.padding(start = 10.dp),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
            }

            if (editing) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    label = { Text("Command") },
                    singleLine = false,
                    minLines = 1,
                    maxLines = 3,
                )
                workspace.availableCommands
                    .filter { it != value }
                    .take(4)
                    .forEach { command ->
                        ActionButton(
                            label = command,
                            onClick = { value = command },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            style = ActionStyle.Neutral,
                            compact = true,
                        )
                    }
                Text(
                    text = "Use {HOST} and {PORT} for the server address. Run only projects you trust.",
                    modifier = Modifier.padding(top = 8.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                ActionButton(
                    label = "Save command",
                    onClick = {
                        onSave(value)
                        editing = false
                    },
                    enabled = value.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun StaticServerPanel(
    workspace: ProjectWorkspace,
    onPreview: () -> Unit,
    onChooseProject: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionLabel("Local server")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Serving locally", style = MaterialTheme.typography.titleMedium)
                RuntimeStatusBadge("Running")
            }
            Text(
                text = "Your selected folder is being served from this phone.",
                modifier = Modifier.padding(top = 8.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            SummaryRow(label = "Address", value = workspace.localUrl)
            ActionButton(
                label = "Open preview",
                onClick = onPreview,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            )
            ActionButton(
                label = "Choose another folder",
                onClick = onChooseProject,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                style = ActionStyle.Secondary,
                compact = true,
            )
            Text(
                text = "Select a folder that contains index.html.",
                modifier = Modifier.padding(top = 8.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun NodeRuntimePanel(
    workspace: ProjectWorkspace,
    state: NodeRuntimeState,
    onPreview: () -> Unit,
    onChooseProject: () -> Unit,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onInstallDependencies: () -> Unit,
    onUpdateLaunchCommand: (String) -> Unit,
) {
    val isError = state.phase == NodeRuntimePhase.Error
    var showLogs by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionLabel("Node.js runtime")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (state.phase) {
                        NodeRuntimePhase.Idle -> "Ready to start"
                        NodeRuntimePhase.Syncing -> "Syncing project"
                        NodeRuntimePhase.Starting -> "Starting"
                        NodeRuntimePhase.Running -> "Running"
                        NodeRuntimePhase.Stopping -> "Stopping"
                        NodeRuntimePhase.Installing -> "Installing packages"
                        NodeRuntimePhase.Error -> "Needs attention"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                RuntimeStatusBadge(state.phase.name, isError)
            }
            Text(
                text = state.message,
                modifier = Modifier.padding(top = 8.dp),
                color = if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            StartCommandEditor(
                workspace = workspace,
                enabled = !state.isBusy && !state.isRunning,
                onSave = onUpdateLaunchCommand,
            )
            if (state.isRunning) {
                SummaryRow(
                    label = "Uptime",
                    value = state.uptimeSeconds?.let(::formatRuntimeDuration) ?: "Starting",
                )
                SummaryRow(
                    label = "Memory",
                    value = state.memoryMb?.let { "$it MB" } ?: "Measuring",
                )
            }
            ActionButton(
                label = if (state.isRunning) "Open project preview" else "Start project",
                onClick = if (state.isRunning) onPreview else onStart,
                enabled = !state.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            )

            if (state.isRunning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionButton(
                        label = "Restart",
                        onClick = onRestart,
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Secondary,
                        compact = true,
                    )
                    ActionButton(
                        label = "Stop",
                        onClick = onStop,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Destructive,
                        compact = true,
                    )
                }
            } else if (state.isBusy) {
                ActionButton(
                    label = "Stop",
                    onClick = onStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    style = ActionStyle.Destructive,
                )
            }

            ActionButton(
                label = if (workspace.hasDependencies) {
                    "Install or update npm packages"
                } else {
                    "Check npm packages"
                },
                onClick = onInstallDependencies,
                enabled = !state.isBusy && !state.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                style = ActionStyle.Neutral,
                compact = true,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ActionButton(
                    label = "Project folder",
                    onClick = onChooseProject,
                    enabled = !state.isBusy,
                    modifier = Modifier.weight(1f),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
                if (state.logs.isNotEmpty()) {
                    ActionButton(
                        label = if (showLogs) "Hide logs" else "Runtime logs",
                        onClick = { showLogs = !showLogs },
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Neutral,
                        compact = true,
                    )
                }
            }
            if (showLogs && state.logs.isNotEmpty()) {
                Text(
                    text = "RUNTIME LOG",
                    modifier = Modifier.padding(top = 16.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    color = LinkoraTheme.colors.textPrimary,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = state.logs.takeLast(12).joinToString("\n") { line ->
                            line.take(320)
                        },
                        modifier = Modifier.padding(14.dp),
                        color = LinkoraTheme.colors.canvas,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhpRuntimePanel(
    workspace: ProjectWorkspace,
    state: PhpRuntimeState,
    onPreview: () -> Unit,
    onChooseProject: () -> Unit,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onUpdateLaunchCommand: (String) -> Unit,
) {
    val isError = state.phase == PhpRuntimePhase.Error
    var showLogs by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionLabel("PHP runtime")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (state.phase) {
                        PhpRuntimePhase.Idle -> "Ready to start"
                        PhpRuntimePhase.Syncing -> "Syncing project"
                        PhpRuntimePhase.Starting -> "Starting"
                        PhpRuntimePhase.Running -> "Running"
                        PhpRuntimePhase.Stopping -> "Stopping"
                        PhpRuntimePhase.Error -> "Needs attention"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                RuntimeStatusBadge(state.phase.name, isError)
            }
            Text(
                text = state.message,
                modifier = Modifier.padding(top = 8.dp),
                color = if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            StartCommandEditor(
                workspace = workspace,
                enabled = !state.isBusy && !state.isRunning,
                onSave = onUpdateLaunchCommand,
            )
            if (state.isRunning) {
                SummaryRow(
                    label = "Uptime",
                    value = state.uptimeSeconds?.let(::formatRuntimeDuration) ?: "Starting",
                )
                SummaryRow(
                    label = "Memory",
                    value = state.memoryMb?.let { "$it MB" } ?: "Measuring",
                )
            }
            ActionButton(
                label = if (state.isRunning) "Open project preview" else "Start project",
                onClick = if (state.isRunning) onPreview else onStart,
                enabled = !state.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            )

            if (state.isRunning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionButton(
                        label = "Restart",
                        onClick = onRestart,
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Secondary,
                        compact = true,
                    )
                    ActionButton(
                        label = "Stop",
                        onClick = onStop,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Destructive,
                        compact = true,
                    )
                }
            } else if (state.isBusy) {
                ActionButton(
                    label = "Stop",
                    onClick = onStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    style = ActionStyle.Destructive,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ActionButton(
                    label = "Project folder",
                    onClick = onChooseProject,
                    enabled = !state.isBusy,
                    modifier = Modifier.weight(1f),
                    style = ActionStyle.Neutral,
                    compact = true,
                )
                if (state.logs.isNotEmpty()) {
                    ActionButton(
                        label = if (showLogs) "Hide logs" else "Runtime logs",
                        onClick = { showLogs = !showLogs },
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Neutral,
                        compact = true,
                    )
                }
            }
            if (showLogs && state.logs.isNotEmpty()) {
                Text(
                    text = "RUNTIME LOG",
                    modifier = Modifier.padding(top = 16.dp),
                    color = LinkoraTheme.colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    color = LinkoraTheme.colors.textPrimary,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = state.logs.takeLast(12).joinToString("\n") { it.take(320) },
                        modifier = Modifier.padding(14.dp),
                        color = LinkoraTheme.colors.canvas,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MariaDbPanel(
    state: MariaDbRuntimeState,
    packState: RuntimePackState,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onExploreDatabase: () -> Unit,
    onManageRuntimes: () -> Unit,
) {
    val isError = state.phase == MariaDbRuntimePhase.Error ||
        packState == RuntimePackState.Invalid ||
        packState == RuntimePackState.Incompatible
    val packReady = packState == RuntimePackState.Ready
    var showConnection by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionLabel("Optional database")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        !packReady -> "MariaDB needs its runtime pack"
                        state.phase == MariaDbRuntimePhase.Idle -> "MariaDB is off"
                        state.phase == MariaDbRuntimePhase.Preparing -> "Preparing database"
                        state.phase == MariaDbRuntimePhase.Starting -> "Starting database"
                        state.phase == MariaDbRuntimePhase.Running -> "MariaDB is running"
                        state.phase == MariaDbRuntimePhase.Stopping -> "Stopping database"
                        else -> "Database needs attention"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                RuntimeStatusBadge(
                    label = if (!packReady) "NOT INSTALLED" else state.phase.name,
                    error = isError,
                )
            }
            Text(
                text = if (!packReady) {
                    "Install the separate MariaDB Runtime Pack to use MySQL-compatible projects."
                } else {
                    state.message
                },
                modifier = Modifier.padding(top = 8.dp),
                color = if (isError) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )

            if (state.isRunning) {
                SummaryRow(
                    label = "Uptime",
                    value = state.uptimeSeconds?.let(::formatRuntimeDuration) ?: "Starting",
                )
                SummaryRow(
                    label = "Memory",
                    value = state.memoryMb?.let { "$it MB" } ?: "Measuring",
                )
            }

            if (!state.isRunning) {
                ActionButton(
                    label = if (packReady) "Start database" else "Open Runtime Manager",
                    onClick = if (packReady) onStart else onManageRuntimes,
                    enabled = !state.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                )
            } else {
                ActionButton(
                    label = "Explore database",
                    onClick = onExploreDatabase,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionButton(
                        label = "Restart",
                        onClick = onRestart,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Secondary,
                        compact = true,
                    )
                    ActionButton(
                        label = "Stop",
                        onClick = onStop,
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Destructive,
                        compact = true,
                    )
                }
            }

            if (state.credentials != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionButton(
                        label = if (showConnection) "Hide connection" else "Connection details",
                        onClick = { showConnection = !showConnection },
                        modifier = Modifier.weight(1f),
                        style = ActionStyle.Neutral,
                        compact = true,
                    )
                    if (state.logs.isNotEmpty()) {
                        ActionButton(
                            label = if (showLogs) "Hide logs" else "Database logs",
                            onClick = { showLogs = !showLogs },
                            modifier = Modifier.weight(1f),
                            style = ActionStyle.Neutral,
                            compact = true,
                        )
                    }
                }
            }

            state.credentials?.takeIf { showConnection }?.let { credentials ->
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    SummaryRow("Host", "${credentials.host}:${credentials.port}")
                    SummaryRow("Database", credentials.database)
                    SummaryRow("Username", credentials.username)
                    SummaryRow("Password", credentials.password)
                }
            }

            if (showLogs && state.logs.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    color = LinkoraTheme.colors.textPrimary,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = state.logs.takeLast(10).joinToString("\n") { it.take(320) },
                        modifier = Modifier.padding(14.dp),
                        color = LinkoraTheme.colors.canvas,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ProjectPreviewScreen(
    workspace: ProjectWorkspace,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var webView by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionButton(
                label = "Back",
                onClick = onBack,
                style = ActionStyle.Neutral,
                compact = true,
            )
            Text(
                text = workspace.name,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            ActionButton(
                label = "Reload",
                onClick = { webView?.reload() },
                style = ActionStyle.Secondary,
                compact = true,
            )
        }
        HorizontalDivider(color = LinkoraTheme.colors.border)
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .windowInsetsPadding(WindowInsets.navigationBars),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val destination = request?.url ?: return true
                            if (
                                destination.scheme == "http" &&
                                destination.host == "127.0.0.1" &&
                                destination.port == 8787
                            ) {
                                return false
                            }
                            return runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, destination))
                                true
                            }.getOrDefault(true)
                        }
                    }
                    loadUrl(workspace.localUrl)
                    webView = this
                }
            },
        )
    }
}

@Composable
private fun StandalonePublishScreen(
    connectorState: TunnelConnectorState,
    connectorReady: Boolean,
    hostingAccess: HostingAccess,
    localNetworkUrl: String?,
    onSelectHostingAccess: (HostingAccess) -> Unit,
    onConnect: (String, String) -> Unit,
    onInstallConnector: () -> Unit,
    onStopConnector: () -> Unit,
    onBack: () -> Unit,
) {
    var hostname by rememberSaveable { mutableStateOf("") }
    var tunnelToken by rememberSaveable { mutableStateOf("") }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    val activeHostname = when (connectorState) {
        is TunnelConnectorState.Starting -> connectorState.hostname
        is TunnelConnectorState.Running -> connectorState.hostname
        is TunnelConnectorState.Reconnecting -> connectorState.hostname
        is TunnelConnectorState.Error -> connectorState.hostname
        TunnelConnectorState.Stopped -> null
    }

    BackHandler(onBack = onBack)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 24.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("Standalone publishing")
                    Text(
                        text = "Use your own connection.",
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
                ActionButton(
                    label = "Back",
                    onClick = onBack,
                    style = ActionStyle.Neutral,
                    compact = true,
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionLabel("Local access")
                    Text(
                        text = localNetworkUrl ?: ProjectWorkspaceManager.LOCAL_URL,
                        modifier = Modifier.padding(top = 10.dp),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (hostingAccess == HostingAccess.LocalNetwork) {
                            "Other devices on the same network can open this address."
                        } else {
                            "Only this phone can open the local address."
                        },
                        modifier = Modifier.padding(top = 6.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    ActionButton(
                        label = if (hostingAccess == HostingAccess.LocalNetwork) {
                            "Use device only"
                        } else {
                            "Share on local network"
                        },
                        onClick = {
                            onSelectHostingAccess(
                                if (hostingAccess == HostingAccess.LocalNetwork) {
                                    HostingAccess.DeviceOnly
                                } else {
                                    HostingAccess.LocalNetwork
                                },
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        style = ActionStyle.Secondary,
                        compact = true,
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionLabel("Own domain")
                    Text(
                        text = "Cloudflare Tunnel",
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    OutlinedTextField(
                        value = hostname,
                        onValueChange = {
                            hostname = it.lowercase().trim()
                            validationError = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        label = { Text("Public hostname") },
                        placeholder = { Text("app.example.com") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = tunnelToken,
                        onValueChange = {
                            tunnelToken = it.trim()
                            validationError = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        label = { Text("Tunnel token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Text(
                        text = "Configure the hostname for http://127.0.0.1:8787 in your Cloudflare tunnel.",
                        modifier = Modifier.padding(top = 8.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    validationError?.let { message ->
                        Text(
                            text = message,
                            modifier = Modifier.padding(top = 10.dp),
                            color = LinkoraTheme.colors.brand,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (!connectorReady) {
                        ActionButton(
                            label = "Install Connector Pack",
                            onClick = onInstallConnector,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp),
                        )
                    } else {
                        ActionButton(
                            label = "Connect domain",
                            onClick = {
                                when {
                                    !STANDALONE_HOSTNAME_PATTERN.matches(hostname) ->
                                        validationError = "Enter a valid hostname such as app.example.com."
                                    tunnelToken.length < 20 ->
                                        validationError = "Enter the tunnel token from Cloudflare."
                                    else -> onConnect(hostname, tunnelToken)
                                }
                            },
                            enabled = connectorState !is TunnelConnectorState.Starting &&
                                connectorState !is TunnelConnectorState.Reconnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp),
                        )
                    }
                }
            }
        }

        if (activeHostname != null) {
            item {
                val status = when (connectorState) {
                    is TunnelConnectorState.Starting -> "Connecting"
                    is TunnelConnectorState.Running -> "Online"
                    is TunnelConnectorState.Reconnecting -> "Reconnecting"
                    is TunnelConnectorState.Error -> "Connection failed"
                    TunnelConnectorState.Stopped -> "Stopped"
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(
                        1.dp,
                        if (connectorState is TunnelConnectorState.Error) LinkoraTheme.colors.brand else LinkoraTheme.colors.success,
                    ),
                    colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SectionLabel("Connection status")
                        Text(
                            text = activeHostname,
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = status,
                            modifier = Modifier.padding(top = 4.dp),
                            color = if (connectorState is TunnelConnectorState.Error) {
                                LinkoraTheme.colors.brand
                            } else {
                                LinkoraTheme.colors.success
                            },
                            fontWeight = FontWeight.Bold,
                        )
                        if (connectorState is TunnelConnectorState.Error) {
                            Text(
                                text = connectorState.message,
                                modifier = Modifier.padding(top = 8.dp),
                                color = LinkoraTheme.colors.textSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        ActionButton(
                            label = "Stop connection",
                            onClick = onStopConnector,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp),
                            style = ActionStyle.Destructive,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

private val STANDALONE_HOSTNAME_PATTERN = Regex(
    "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$",
)

@Composable
private fun PublishScreen(
    state: PublishUiState,
    connectorState: TunnelConnectorState,
    onClaimHostname: (String, String) -> Unit,
    onConnectHostname: (ManagedHostname) -> Unit,
    onRetry: () -> Unit,
    onStopConnector: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 28.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            ActionButton(
                label = "Back to project",
                onClick = onBack,
                style = ActionStyle.Neutral,
                compact = true,
            )
            SectionLabel("LINKORA PUBLISHING")
            Text(
                text = "Assign a public URL.",
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = "The URL routes to the real local server running on this phone.",
                modifier = Modifier.padding(top = 12.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        when (state) {
            PublishUiState.Loading -> item {
                StatusPanel("LOADING WORKSPACE", "Checking your hostname pools and existing URLs...")
            }

            is PublishUiState.Working -> item {
                StatusPanel("ASSIGNING URL", state.message)
            }

            is PublishUiState.Error -> item {
                StatusPanel("PUBLISHING NEEDS ATTENTION", state.message, error = true)
                ActionButton(
                    label = "Try again",
                    onClick = onRetry,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }

            is PublishUiState.Ready -> item {
                ReadyPublishPanel(
                    state = state,
                    onClaimHostname = onClaimHostname,
                    onConnectHostname = onConnectHostname,
                )
            }

            is PublishUiState.Published -> item {
                PublishedPanel(
                    state = state,
                    connectorState = connectorState,
                    onStopConnector = onStopConnector,
                )
            }
        }
    }
}

@Composable
private fun ReadyPublishPanel(
    state: PublishUiState.Ready,
    onClaimHostname: (String, String) -> Unit,
    onConnectHostname: (ManagedHostname) -> Unit,
) {
    var label by rememberSaveable { mutableStateOf("") }
    var selectedPoolId by rememberSaveable { mutableStateOf<String?>(null) }
    var poolMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state.pools) {
        if (selectedPoolId !in state.pools.map { it.id }) {
            selectedPoolId = state.pools.firstOrNull()?.id
        }
    }
    val selectedPool = state.pools.firstOrNull { it.id == selectedPoolId }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.hostnames.isNotEmpty()) {
            SectionLabel("EXISTING MANAGED URLS")
            state.hostnames.forEach { hostname ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = LinkoraTheme.colors.surface,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = hostname.hostname,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = hostname.status,
                                modifier = Modifier.padding(top = 4.dp),
                                color = LinkoraTheme.colors.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                            )
                        }
                        ActionButton(
                            label = "Connect",
                            onClick = { onConnectHostname(hostname) },
                            enabled = hostname.tunnelId != null,
                            compact = true,
                        )
                    }
                }
            }
            HorizontalDivider(color = LinkoraTheme.colors.border)
        }

        SectionLabel("NEW LINKORA URL")
        if (state.pools.isEmpty()) {
            StatusPanel("NO DOMAIN POOLS", "No active Linkora domain pool is available.", error = true)
            return@Column
        }

        Text(
            text = "DOMAIN",
            color = LinkoraTheme.colors.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            ActionButton(
                label = selectedPool?.domain ?: "Choose a domain",
                onClick = { poolMenuOpen = true },
                modifier = Modifier.fillMaxWidth(),
                style = ActionStyle.Neutral,
            )
            DropdownMenu(
                expanded = poolMenuOpen,
                onDismissRequest = { poolMenuOpen = false },
            ) {
                state.pools.forEach { pool ->
                    DropdownMenuItem(
                        text = { Text(pool.domain) },
                        onClick = {
                            selectedPoolId = pool.id
                            poolMenuOpen = false
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = label,
            onValueChange = { value ->
                label = value.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(63)
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Hostname label") },
            supportingText = {
                Text("${label.ifBlank { "your-name" }}.${selectedPool?.domain.orEmpty()}")
            },
            singleLine = true,
        )
        ActionButton(
            label = "Reserve and connect",
            onClick = { selectedPoolId?.let { onClaimHostname(label, it) } },
            enabled = label.isNotBlank() && selectedPoolId != null,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PublishedPanel(
    state: PublishUiState.Published,
    connectorState: TunnelConnectorState,
    onStopConnector: () -> Unit,
) {
    val context = LocalContext.current
    val matchingState = when (connectorState) {
        is TunnelConnectorState.Starting -> connectorState.takeIf {
            it.hostname == state.hostname
        }
        is TunnelConnectorState.Running -> connectorState.takeIf {
            it.hostname == state.hostname
        }
        is TunnelConnectorState.Reconnecting -> connectorState.takeIf {
            it.hostname == state.hostname
        }
        is TunnelConnectorState.Error -> connectorState.takeIf {
            it.hostname == state.hostname
        }
        TunnelConnectorState.Stopped -> null
    }
    val statusLabel = when (matchingState) {
        is TunnelConnectorState.Running -> "ONLINE"
        is TunnelConnectorState.Reconnecting -> "RECONNECTING"
        is TunnelConnectorState.Error -> "CONNECTION FAILED"
        else -> "CONNECTING"
    }
    val statusMessage = when (matchingState) {
        is TunnelConnectorState.Running ->
            "This phone is serving the selected project at https://${state.hostname}."
        is TunnelConnectorState.Reconnecting ->
            "Linkora is restoring the connection after a network interruption."
        is TunnelConnectorState.Error -> matchingState.message
        is TunnelConnectorState.Starting ->
            "Linkora is starting the built-in connector on this phone."
        TunnelConnectorState.Stopped, null ->
            "The connector stopped. Go back and select this hostname to reconnect."
    }
    val canStop = matchingState is TunnelConnectorState.Starting ||
        matchingState is TunnelConnectorState.Running ||
        matchingState is TunnelConnectorState.Reconnecting
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, LinkoraTheme.colors.success),
        colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            SectionLabel(statusLabel)
            Text(
                text = state.hostname,
                modifier = Modifier.padding(top = 10.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = statusMessage,
                modifier = Modifier.padding(top = 12.dp),
                color = if (matchingState is TunnelConnectorState.Error) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (matchingState is TunnelConnectorState.Running) {
                ActionButton(
                    label = "Open website",
                    onClick = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://${state.hostname}")),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                )
            }
            if (canStop) {
                ActionButton(
                    label = "Stop publishing",
                    onClick = onStopConnector,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    style = ActionStyle.Destructive,
                )
            }
        }
    }
}

@Composable
private fun StatusPanel(
    label: String,
    message: String,
    error: Boolean = false,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, if (error) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionLabel(label)
            Text(
                text = message,
                modifier = Modifier.padding(top = 8.dp),
                color = if (error) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun AuthenticationStatusCard(
    authState: AuthUiState,
    onReopenBrowser: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
        colors = CardDefaults.cardColors(containerColor = LinkoraTheme.colors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            when (authState) {
                AuthUiState.Restoring -> {
                    SectionLabel("CHECKING SESSION")
                    Text(
                        text = "Looking for a saved Linkora account...",
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                AuthUiState.SignedOut -> {
                    SectionLabel("NOT CONNECTED")
                    Text(
                        text = "Sign in through linkora.top to connect this device without sharing your password with the app.",
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                AuthUiState.Starting -> {
                    SectionLabel("STARTING SECURE SIGN-IN")
                    Text(
                        text = "Requesting a one-time device authorization code...",
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is AuthUiState.AwaitingApproval -> {
                    SectionLabel("WAITING FOR APPROVAL")
                    Text(
                        text = authState.userCode,
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.brand,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        text = "Confirm this code in the browser, approve Linkora Android, then return here. The app will finish automatically.",
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    ActionButton(
                        label = "Open browser again",
                        onClick = onReopenBrowser,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        style = ActionStyle.Secondary,
                    )
                }

                is AuthUiState.SignedIn -> {
                    SectionLabel("ACCOUNT CONNECTED")
                    Text(
                        text = authState.session.email,
                        modifier = Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Hostname quota: ${authState.session.hostnameQuota}",
                        modifier = Modifier.padding(top = 6.dp),
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is AuthUiState.Error -> {
                    SectionLabel("SIGN-IN NEEDS ATTENTION")
                    Text(
                        text = authState.message,
                        modifier = Modifier.padding(top = 10.dp),
                        color = LinkoraTheme.colors.brand,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: ActionStyle = ActionStyle.Primary,
    compact: Boolean = false,
) {
    val colors = when (style) {
        ActionStyle.Primary -> ButtonDefaults.buttonColors(
            containerColor = LinkoraTheme.colors.brandButton,
            contentColor = LinkoraTheme.colors.onBrandButton,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        )
        ActionStyle.Secondary -> ButtonDefaults.buttonColors(
            containerColor = LinkoraTheme.colors.surface,
            contentColor = LinkoraTheme.colors.brand,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        )
        ActionStyle.Neutral -> ButtonDefaults.buttonColors(
            containerColor = LinkoraTheme.colors.surface,
            contentColor = LinkoraTheme.colors.textPrimary,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        )
        ActionStyle.Destructive -> ButtonDefaults.buttonColors(
            containerColor = LinkoraTheme.colors.brandSoft,
            contentColor = LinkoraTheme.colors.brand,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        )
    }
    val border = when (style) {
        ActionStyle.Primary -> null
        ActionStyle.Secondary, ActionStyle.Destructive -> BorderStroke(
            1.dp,
            if (enabled) LinkoraTheme.colors.brand else LinkoraTheme.colors.borderStrong,
        )
        ActionStyle.Neutral -> BorderStroke(1.dp, LinkoraTheme.colors.border)
    }

    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = if (compact) 42.dp else 48.dp),
        shape = MaterialTheme.shapes.small,
        colors = colors,
        border = border,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = if (compact) 12.dp else 16.dp,
            vertical = 8.dp,
        ),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = LinkoraTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = value,
            modifier = Modifier.padding(start = 16.dp),
            color = LinkoraTheme.colors.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun formatRuntimeDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3_600
    val minutes = totalSeconds % 3_600 / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = LinkoraTheme.colors.brand,
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
    )
}
