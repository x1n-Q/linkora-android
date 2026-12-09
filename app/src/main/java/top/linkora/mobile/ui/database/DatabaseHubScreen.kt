package top.linkora.mobile.ui.database

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.linkora.mobile.database.DatabaseHubSnapshot
import top.linkora.mobile.database.DatabaseMarketplaceSuggestion
import top.linkora.mobile.database.DatabaseModelGuide
import top.linkora.mobile.database.DatabaseProviderCard
import top.linkora.mobile.database.DatabaseProviderHub
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.ui.theme.LinkoraTheme

@Composable
fun DatabaseHubScreen(
    snapshot: DatabaseHubSnapshot,
    selectedProjectKind: ProjectKind,
    activeProjectKind: ProjectKind?,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    installingMarketplaceIds: Set<String>,
    onBack: () -> Unit,
    onSelectProjectKind: (ProjectKind) -> Unit,
    onOpenSqlite: (ProjectKind) -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onOpenMariaDbExplorer: () -> Unit,
    onStartValkey: () -> Unit = {},
    onRestartValkey: () -> Unit = {},
    onStopValkey: () -> Unit = {},
    onOpenValkeyExplorer: () -> Unit = {},
    onInstallMarketplaceListing: (MarketplaceListing) -> Unit,
    onOpenMarketplace: () -> Unit,
    onOpenRuntimeManager: () -> Unit,
    onOpenExternalProvider: (DatabaseProviderCard) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    var selectedEngine by androidx.compose.runtime.remember(selectedProjectKind) {
        androidx.compose.runtime.mutableStateOf(
            top.linkora.mobile.database.ProjectDatabasePreferences.loadEngine(context, selectedProjectKind),
        )
    }
    val sqliteFileName = androidx.compose.runtime.remember(selectedProjectKind) {
        top.linkora.mobile.database.ProjectDatabasePreferences.loadSqliteDatabase(context, selectedProjectKind)
    }
    val sqliteReady = snapshot.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_SQLITE }
    val mariaDbReady = snapshot.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_MARIADB }
    val availableEngines = buildList {
        add(top.linkora.mobile.database.ProjectDatabaseEngine.Auto)
        if (sqliteReady) add(top.linkora.mobile.database.ProjectDatabaseEngine.Sqlite)
        if (mariaDbReady) add(top.linkora.mobile.database.ProjectDatabaseEngine.MariaDb)
    }
    val effectiveEngine = top.linkora.mobile.database.ProjectDatabaseEnvironment.resolveEffectiveEngine(
        selected = selectedEngine,
        sqliteReady = sqliteReady,
        mariaDbReady = mariaDbReady,
        mariaDbRunning = mariaDbRuntimeState.isRunning,
    )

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
                        text = "Databases",
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = onOpenRuntimeManager) {
                        Text("Runtimes", color = LinkoraTheme.colors.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                HubSectionLabel("Project Scope")
            }
            item {
                ProjectScopeSelectorCard(
                    selectedProjectKind = selectedProjectKind,
                    activeProjectKind = activeProjectKind,
                    onSelectProjectKind = onSelectProjectKind,
                )
            }

            if (selectedProjectKind != ProjectKind.Static && (sqliteReady || mariaDbReady)) {
                item { HubSectionLabel("Active Runtime Engine") }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = LinkoraTheme.colors.actionSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    availableEngines.forEach { engine ->
                                        val isSelected = selectedEngine == engine
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    selectedEngine = engine
                                                    top.linkora.mobile.database.ProjectDatabasePreferences.saveEngine(
                                                        context,
                                                        selectedProjectKind,
                                                        engine,
                                                    )
                                                },
                                            color = if (isSelected) LinkoraTheme.colors.surface else androidx.compose.ui.graphics.Color.Transparent,
                                            shape = RoundedCornerShape(6.dp),
                                            border = if (isSelected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                                        ) {
                                            Text(
                                                text = engine.label,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                                textAlign = TextAlign.Center,
                                                color = if (isSelected) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.textSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = when (effectiveEngine) {
                                    top.linkora.mobile.database.ProjectDatabaseEngine.Sqlite ->
                                        "DB_CONNECTION=sqlite · DB_DATABASE=$sqliteFileName"
                                    else ->
                                        "DB_CONNECTION=mysql · 127.0.0.1:${mariaDbRuntimeState.credentials?.port ?: 3307}"
                                },
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = LinkoraTheme.colors.success,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (snapshot.isEmptyState) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "No database runtime installed",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = LinkoraTheme.colors.textPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HubButton(
                                    label = "Modules",
                                    onClick = onOpenMarketplace,
                                    modifier = Modifier.weight(1f),
                                    primary = true,
                                )
                                HubButton(
                                    label = "Runtimes",
                                    onClick = onOpenRuntimeManager,
                                    modifier = Modifier.weight(1f),
                                    primary = false,
                                )
                            }
                        }
                    }
                }
            }

            if (snapshot.readyProviders.isNotEmpty()) {
                item { HubSectionLabel("Ready") }
                items(snapshot.readyProviders, key = { it.id }) { provider ->
                    ReadyProviderCard(
                        provider = provider,
                        selectedProjectKind = selectedProjectKind,
                        mariaDbRuntimeState = mariaDbRuntimeState,
                        valkeyRuntimeState = valkeyRuntimeState,
                        onOpenSqlite = { onOpenSqlite(selectedProjectKind) },
                        onStartMariaDb = onStartMariaDb,
                        onRestartMariaDb = onRestartMariaDb,
                        onStopMariaDb = onStopMariaDb,
                        onOpenMariaDbExplorer = onOpenMariaDbExplorer,
                        onStartValkey = onStartValkey,
                        onRestartValkey = onRestartValkey,
                        onStopValkey = onStopValkey,
                        onOpenValkeyExplorer = onOpenValkeyExplorer,
                        onOpenExternalProvider = { onOpenExternalProvider(provider) },
                    )
                }
            }

            if (snapshot.diagnosticProviders.isNotEmpty()) {
                item { HubSectionLabel("Attention") }
                items(snapshot.diagnosticProviders, key = { "diag:${it.id}" }) { provider ->
                    DiagnosticProviderCard(
                        provider = provider,
                        onOpenRuntimeManager = onOpenRuntimeManager,
                    )
                }
            }

            if (snapshot.marketplaceSuggestions.isNotEmpty()) {
                item { HubSectionLabel("Available") }
                items(snapshot.marketplaceSuggestions, key = { it.listing.id }) { suggestion ->
                    MarketplaceSuggestionCard(
                        suggestion = suggestion,
                        installing = suggestion.listing.id in installingMarketplaceIds,
                        onInstall = { onInstallMarketplaceListing(suggestion.listing) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HubSectionLabel(label: String) {
    Text(
        text = label.uppercase(),
        color = LinkoraTheme.colors.textSecondary,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 2.dp, start = 2.dp),
    )
}

@Composable
private fun ProjectScopeSelectorCard(
    selectedProjectKind: ProjectKind,
    activeProjectKind: ProjectKind?,
    onSelectProjectKind: (ProjectKind) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.actionSurface,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ProjectKind.entries.forEach { kind ->
                val selected = kind == selectedProjectKind
                val label = when (kind) {
                    ProjectKind.Static -> "Static"
                    ProjectKind.Node -> "Node.js"
                    ProjectKind.Php -> "PHP"
                }
                val suffix = if (kind == activeProjectKind) " ·" else ""
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectProjectKind(kind) },
                    color = if (selected) LinkoraTheme.colors.surface else androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(7.dp),
                    border = if (selected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                ) {
                    Text(
                        text = "$label$suffix",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        textAlign = TextAlign.Center,
                        color = if (selected) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadyProviderCard(
    provider: DatabaseProviderCard,
    selectedProjectKind: ProjectKind,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState,
    onOpenSqlite: () -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onOpenMariaDbExplorer: () -> Unit,
    onStartValkey: () -> Unit,
    onRestartValkey: () -> Unit,
    onStopValkey: () -> Unit,
    onOpenValkeyExplorer: () -> Unit,
    onOpenExternalProvider: () -> Unit = {},
) {
    val isServerProvider = provider.id == DatabaseProviderHub.PROVIDER_MARIADB ||
        provider.id == DatabaseProviderHub.PROVIDER_VALKEY
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = provider.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${provider.model.label} · v${provider.version.removePrefix("v")}",
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    text = when {
                        isServerProvider && provider.isServerRunning -> "Running"
                        isServerProvider -> "Stopped"
                        else -> "Ready"
                    },
                    color = if (isServerProvider && !provider.isServerRunning) {
                        LinkoraTheme.colors.textSecondary
                    } else {
                        LinkoraTheme.colors.success
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Text(
                text = provider.statusSummary,
                color = LinkoraTheme.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = provider.capabilitiesSummary,
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )

            when (provider.id) {
                DatabaseProviderHub.PROVIDER_SQLITE -> {
                    val projectLabel = when (selectedProjectKind) {
                        ProjectKind.Static -> "Static"
                        ProjectKind.Node -> "Node.js"
                        ProjectKind.Php -> "PHP"
                    }
                    HubButton(
                        label = "Open SQLite ($projectLabel)",
                        onClick = onOpenSqlite,
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                }

                DatabaseProviderHub.PROVIDER_MARIADB -> {
                    val busy = mariaDbRuntimeState.isBusy
                    val running = mariaDbRuntimeState.isRunning
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!running) {
                            HubButton(
                                label = if (busy) "Starting..." else "Start server",
                                onClick = onStartMariaDb,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                primary = true,
                            )
                        } else {
                            HubButton(
                                label = "Explore",
                                onClick = onOpenMariaDbExplorer,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                primary = true,
                            )
                            HubButton(
                                label = "Restart",
                                onClick = onRestartMariaDb,
                                enabled = !busy,
                                primary = false,
                            )
                            HubButton(
                                label = "Stop",
                                onClick = onStopMariaDb,
                                enabled = !busy,
                                primary = false,
                            )
                        }
                    }
                }

                DatabaseProviderHub.PROVIDER_VALKEY -> {
                    val busy = valkeyRuntimeState.isBusy
                    val running = valkeyRuntimeState.isRunning
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!running) {
                            HubButton(
                                label = if (busy) "Starting..." else "Start server",
                                onClick = onStartValkey,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                primary = true,
                            )
                        } else {
                            HubButton(
                                label = "Explore",
                                onClick = onOpenValkeyExplorer,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                primary = true,
                            )
                            HubButton(
                                label = "Restart",
                                onClick = onRestartValkey,
                                enabled = !busy,
                                primary = false,
                            )
                            HubButton(
                                label = "Stop",
                                onClick = onStopValkey,
                                enabled = !busy,
                                primary = false,
                            )
                        }
                    }
                }

                else -> {
                    if (provider.openAction != null) {
                        HubButton(
                            label = "Open ${provider.displayName}",
                            onClick = onOpenExternalProvider,
                            modifier = Modifier.fillMaxWidth(),
                            primary = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticProviderCard(
    provider: DatabaseProviderCard,
    onOpenRuntimeManager: () -> Unit,
) {
    val heading = when (provider.packState) {
        RuntimePackState.Invalid -> "${provider.displayName} failed verification"
        RuntimePackState.Incompatible -> "${provider.displayName} is incompatible"
        else -> provider.displayName
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.brand),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(heading, style = MaterialTheme.typography.titleMedium, color = LinkoraTheme.colors.brand)
            Text(
                text = provider.statusSummary,
                color = LinkoraTheme.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
            )
            HubButton(
                label = "Open runtimes",
                onClick = onOpenRuntimeManager,
                primary = false,
            )
        }
    }
}

@Composable
private fun MarketplaceSuggestionCard(
    suggestion: DatabaseMarketplaceSuggestion,
    installing: Boolean,
    onInstall: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = suggestion.listing.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${suggestion.model.label} · ${suggestion.listing.trust.label} · v${suggestion.listing.version.removePrefix("v")}",
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                HubButton(
                    label = if (installing) "Downloading..." else "Install",
                    onClick = onInstall,
                    enabled = !installing,
                    primary = true,
                )
            }
            Text(
                text = suggestion.listing.summary,
                color = LinkoraTheme.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun DatabaseModelsGuideCard(
    guides: List<DatabaseModelGuide>,
    driverSeparationNote: String,
    showRuntimeManagerShortcut: Boolean,
    onOpenMarketplace: () -> Unit,
    onOpenRuntimeManager: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Database types in Linkora", style = MaterialTheme.typography.titleMedium)
            guides.forEachIndexed { index, guide ->
                if (index > 0) HorizontalDivider(color = LinkoraTheme.colors.border)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = guide.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (guide.availableNow) guide.modelLabel else "${guide.modelLabel} · Future module",
                            color = LinkoraTheme.colors.textSecondary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Text(
                        text = guide.summary,
                        color = LinkoraTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            HorizontalDivider(color = LinkoraTheme.colors.border)
            Text(
                text = driverSeparationNote,
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (showRuntimeManagerShortcut) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubButton("Browse Marketplace", onOpenMarketplace, primary = false)
                    HubButton("Runtimes", onOpenRuntimeManager, primary = false)
                }
            }
        }
    }
}

@Composable
private fun HubButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) LinkoraTheme.colors.brandButton else LinkoraTheme.colors.surface,
            contentColor = if (primary) LinkoraTheme.colors.onBrandButton else LinkoraTheme.colors.textPrimary,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        ),
        border = if (primary) null else BorderStroke(1.dp, LinkoraTheme.colors.border),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
